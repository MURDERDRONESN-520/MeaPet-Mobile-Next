/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.tts

import android.util.Log
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.tts.audio.TtsAudioPlayer
import com.meapet.mobile.tts.audio.floatToPcm16
import com.meapet.mobile.tts.engine.TtsEngine
import com.meapet.mobile.tts.model.TtsModelManager
import com.meapet.mobile.tts.model.TtsModelState
import com.meapet.mobile.tts.text.TtsTextNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/**
 * TTS 门面：开关判断 + 归一化 + 逐句流式合成播放。
 *
 * 主界面与悬浮窗两路 LLM 回复都汇聚到这里：[speak] 先查对应开关与模型就绪，
 * 满足则「归一化 → sherpa 逐句合成 → 首块即开播 → 边合成边写 AudioTrack」。
 * 新回复到达时取消上一段（旧话不念完；回调返回 false 让引擎中止剩余句子）。
 *
 * ## 并发
 * - [speakSeq]：native 合成无法被 `Job.cancel()` 打断，每个分块回调前都要校验自己仍是最新，
 *   否则旧消息的分块会盖掉新消息的播放（表现为"最新回复无声"）；过期时回调返回 false
 *   让引擎尽早中止剩余句子。
 * - [synthMutex]：sherpa 的 `generateWithConfigAndCallback` 非线程安全，且取消挡不住在途
 *   native 调用，用互斥锁把在途合成串行化；拿到锁后先复查序号与模型状态（非 Ready 视为模型
 *   目录正被替换/删除），过期或模型未就绪直接放弃，不浪费一次推理、也不会在删除/替换期间
 *   重建 OfflineTts。[releaseEngine] 用**同一把锁**，保证释放不会与在途合成并发
 *   （否则是 native use-after-free）。
 */
class TtsManager(
    private val settingsManager: SettingsManager,
    private val modelManager: TtsModelManager,
    private val engine: TtsEngine,
    private val normalizer: TtsTextNormalizer,
    private val player: TtsAudioPlayer,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "TtsManager"

        /** 单次合成的最大字符数：超长回复合成占用内存/时间线性增长，超出后截断朗读（不影响文字显示）。 */
        private const val MAX_SYNTH_CHARS = 200

        /** 设置里的 lengthScale 合法范围（与设置页滑杆一致）。 */
        private const val LENGTH_SCALE_MIN = 0.5f
        private const val LENGTH_SCALE_MAX = 2.0f

        /**
         * TTS 开始播放时的回调（互斥：停掉未完的触摸语音）。
         * 由 app 容器注入，避免 tts 包反向依赖 live2d。
         */
        @Volatile
        var onPlaybackStart: (() -> Unit)? = null
    }

    /** 发声来源。 */
    enum class Source { MAIN, OVERLAY }

    /** 是否正在播放（驱动喇叭图标变色）。合成阶段为 false，真正出声才置 true。 */
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /** 本次会话（内存）语音是否被临时关闭；不持久化，重启 App 即恢复。 */
    private val _sessionMuted = MutableStateFlow(false)
    val sessionMuted: StateFlow<Boolean> = _sessionMuted.asStateFlow()

    init {
        // 真实播放完成（硬件播放头到末尾帧）→ 解除播放中标记
        player.onPlaybackComplete = { _isPlaying.value = false }
    }

    /** 切换本次会话的语音开关（快捷静音按钮用）。关闭时同时停止当前朗读。 */
    fun toggleSessionMute() {
        val muted = !_sessionMuted.value
        _sessionMuted.value = muted
        if (muted) stop()
    }

    @Volatile
    private var currentJob: Job? = null

    /** 在途合成互斥（sherpa generate 非线程安全，且协作式取消挡不住 native 调用）。 */
    private val synthMutex = Mutex()

    /** speak 序号（原子递增）：合成完成后、播放前校验自己仍是最新。 */
    private val speakSeq = AtomicInteger(0)

    /**
     * 朗读一条助手回复。开关关闭 / 会话静音 / 模型未就绪时静默跳过（不影响文字显示）。
     *
     * @param message 助手消息（content 已剥协议块）
     * @param source 触发来源（决定用哪个开关）
     */
    fun speak(message: ChatMessage, source: Source) {
        speakInternal(text = message.content, checkEnabled = { isEnabledFor(source) }, tag = "speak($source)")
    }

    /**
     * 设置页「试听」用：跳过来源开关（该入口本身就是用户主动操作），仍尊重会话静音与模型就绪。
     */
    fun speakPreview(text: String) {
        speakInternal(text = text, checkEnabled = { true }, tag = "speakPreview")
    }

    private fun speakInternal(text: String, checkEnabled: () -> Boolean, tag: String) {
        Log.d(TAG, "$tag 进入，content ${text.trim().length} 字")
        if (!checkEnabled()) {
            Log.d(TAG, "$tag: 开关关闭，跳过朗读")
            return
        }
        if (_sessionMuted.value) {
            Log.d(TAG, "本次会话已静音，跳过朗读")
            return
        }
        if (modelManager.state.value != TtsModelState.Ready) {
            Log.d(TAG, "模型未就绪（state=${modelManager.state.value}），跳过朗读")
            return
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            Log.d(TAG, "$tag: content 空白，跳过")
            return
        }
        val clipped = if (trimmed.length > MAX_SYNTH_CHARS) {
            Log.w(TAG, "文本超长（${trimmed.length} 字），截断为前 $MAX_SYNTH_CHARS 字朗读")
            trimmed.substring(0, MAX_SYNTH_CHARS)
        } else {
            trimmed
        }
        // 主界面/悬浮窗语音受剥括号开关控制；系统气泡朗读/OCR 朗读不走这条（走 speakLongText 默认 false）
        startSpeakJob(listOf(clipped), tag, stripParentheses = true)
    }

    /**
     * 长文朗读（日记详情页朗读按钮/自动朗读用）。显式入口同 [speakPreview] 口径：
     * 不查来源开关（这个入口本身就是用户主动操作），仍尊重会话静音与模型就绪。
     * 与 speakPreview 的差别只在长度：按句切段（[splitIntoSpeakChunks]，每段 ≤ [MAX_SYNTH_CHARS]）
     * 在同一任务里顺序合成播放，整篇念完不截断；段间复查会话静音（听到一半静音，余下不念）。
     * 打断/stop 语义不变：抢占（新 speak/stop）取消任务即断链。
     */
    fun speakLongText(text: String, stripParentheses: Boolean = false) {
        Log.d(TAG, "speakLongText 进入，content ${text.trim().length} 字")
        if (_sessionMuted.value) {
            Log.d(TAG, "speakLongText: 本次会话已静音，跳过朗读")
            return
        }
        if (modelManager.state.value != TtsModelState.Ready) {
            Log.d(TAG, "speakLongText: 模型未就绪（state=${modelManager.state.value}），跳过朗读")
            return
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            Log.d(TAG, "speakLongText: 文本空白，跳过")
            return
        }
        startSpeakJob(splitIntoSpeakChunks(trimmed, MAX_SYNTH_CHARS), "speakLongText", stripParentheses)
    }

    /**
     * speak 与 speakLongText 的共用出口：抢占旧发言权后逐段「合成 → 流式播出」，段间复查序号。
     * 多段（链播）在每段播出后等排空再合下一段——[TtsAudioPlayer.startStreaming] 会先掐掉
     * 在播的段，不等就把句尾截断；单段保持既有形状（收尾由 player 完成回调自然接管）。
     */
    private fun startSpeakJob(chunks: List<String>, tag: String, stripParentheses: Boolean) {
        // lengthScale 越大读得越慢；sherpa 用 speed = 1 / lengthScale
        val lengthScale = settingsManager.getTtsLengthScale().toFloat()
            .coerceIn(LENGTH_SCALE_MIN, LENGTH_SCALE_MAX)
        val speed = 1.0f / lengthScale

        // 抢占最新发言权（见类注释 speakSeq）
        val mySeq = speakSeq.incrementAndGet()

        // 打断上一段：取消合成 + 停止播放；同时复位播放中标记（新段合成期间不亮）
        currentJob?.cancel()
        player.stop()
        _isPlaying.value = false

        // 合成放 IO 线程池：首次合成要加载 75MB 模型 + 8.9MB lexicon（IO 密集），
        // ONNX 推理走 native 计算，都不应挤占 Dispatchers.Default（它还承载其他协程）。
        currentJob = scope.launch(Dispatchers.IO) {
            try {
                for ((index, chunk) in chunks.withIndex()) {
                    // 段间复查：被更新的 speak/stop 取代 → 立刻收链（不再浪费推理）
                    if (mySeq != speakSeq.get()) return@launch
                    val chunkTag = if (chunks.size == 1) tag else "$tag#${index + 1}/${chunks.size}"
                    // 剥括号（tts-skip-parentheses）：仅主界面/悬浮窗语音、日记朗读、聊天气泡菜单朗读
                    // 这些来源受开关控制；系统气泡朗读与 OCR 朗读传 stripParentheses=false 不受影响。
                    // 只读合成输入，不改原文显示/入库/上下文；按段处理，跨段括号未闭合则保留原文。
                    val forSpeech = if (stripParentheses && settingsManager.isTtsSkipParentheses()) {
                        com.meapet.mobile.tts.text.TtsParenthesesSkipper.strip(chunk)
                    } else chunk
                    val normalized = normalizer.normalize(forSpeech)
                    if (normalized.isBlank()) {
                        Log.w(TAG, "$chunkTag: 归一化后为空，跳过该段")
                        continue
                    }
                    Log.d(TAG, "$chunkTag: 开始流式合成（${normalized.length} 字, speed=$speed）")
                    synthesizeAndStream(normalized, speed, mySeq, chunkTag)
                    if (chunks.size > 1 && mySeq == speakSeq.get()) {
                        // 等本段播完（player 排空）再续下一段；被抢占时序号失效即出循环
                        while (player.isPlaying && mySeq == speakSeq.get()) delay(50)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                Log.d(TAG, "$tag: 合成被取消（上一段被打断）")
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "合成失败（${chunks.firstOrNull()?.length ?: 0} 字）", e)
                if (mySeq == speakSeq.get()) {
                    player.stop()
                    _isPlaying.value = false
                }
            }
        }
    }

    /**
     * 单段「合成 + 流式播出」核心（[startSpeakJob] 的段内件）。
     * 串行化在途合成；拿到锁后复查序号与模型状态：序号过期 → 不再浪费一次推理；
     * 模型已非 Ready → 目录可能正被替换/删除（SettingsViewModel 会先 markMutating 再
     * releaseEngine），此时重建 OfflineTts 会加载到半套/已删文件，直接放弃。
     * 返回只代表本段合成与入队完成，**不等待播完**（链播的段间等待在 [startSpeakJob]）。
     */
    private suspend fun synthesizeAndStream(normalized: String, speed: Float, mySeq: Int, tag: String) {
        val speakStartedAt = System.nanoTime()
        var streamGen = -1
        var chunkCount = 0
        var firstChunkMs = -1L
        synthMutex.withLock {
            if (mySeq != speakSeq.get()) {
                Log.d(TAG, "$tag: 合成前已被更新的 speak/stop 取代（seq=$mySeq），放弃")
                return
            }
            if (modelManager.state.value != TtsModelState.Ready) {
                Log.d(TAG, "$tag: 模型已非就绪（state=${modelManager.state.value}），放弃")
                return
            }
            val completed = engine.synthesizeStreaming(normalized, speed) { audio ->
                when {
                    // 合成期间可能有更新的 speak/stop（cancel 对 native 推理无效）：
                    // 返回 false 让引擎中止剩余句子
                    mySeq != speakSeq.get() -> false
                    audio.samples.isEmpty() -> true
                    else -> {
                        if (streamGen < 0) {
                            // 首块到达才算"开始播放"（合成 / 排队阶段喇叭保持熄灭）
                            streamGen = player.startStreaming(audio.sampleRate)
                            firstChunkMs = (System.nanoTime() - speakStartedAt) / 1_000_000
                            _isPlaying.value = true
                            onPlaybackStart?.invoke()   // 互斥：停掉未完的触摸语音
                            Log.d(
                                TAG,
                                "$tag: 首块到达（${audio.samples.size} 样本 ${audio.sampleRate}Hz，" +
                                    "${firstChunkMs}ms），开始播放",
                            )
                        }
                        chunkCount++
                        player.writeStreaming(streamGen, floatToPcm16(audio.samples))
                    }
                }
            }
            if (completed && mySeq == speakSeq.get()) {
                if (streamGen >= 0) {
                    player.finishStreaming(streamGen)
                    Log.d(
                        TAG,
                        "$tag: 流式合成完成（首块 ${firstChunkMs}ms，分块=$chunkCount），等待播完",
                    )
                } else {
                    Log.w(TAG, "$tag: 合成为空（0 分块），静默跳过（无声！）")
                    _isPlaying.value = false
                }
            } else {
                Log.d(TAG, "$tag: 流式中止（completed=$completed 分块=$chunkCount）")
            }
        }
    }

    /** 停止当前朗读并取消待合成任务。 */
    fun stop() {
        Log.d(TAG, "stop() 调用（取消合成 + 停播放）")
        speakSeq.incrementAndGet()   // 让在途合成完成后自行丢弃（cancel 挡不住 native 推理）
        currentJob?.cancel()
        currentJob = null
        player.stop()
        _isPlaying.value = false
    }

    /** 释放播放器（整个 App 退出时调用）；推理引擎由 [releaseEngine] 单独释放。 */
    fun release() {
        stop()
        player.release()
    }

    /**
     * 删除/导入模型前调用：停止播放/合成并释放底层 OfflineTts（75MB 模型 + 8.9MB lexicon 的 native 内存）。
     * 之后若重新下载模型，引擎会在下次合成时按新模型懒加载重建。
     *
     * **必须是 suspend**：sherpa 的 generateWithConfigAndCallback 是阻塞 native 调用，stop() 取消不掉；
     * 这里用同一把 [synthMutex] 等完在途合成再释放，避免 release 与 synthesizeStreaming 并发访问
     * 已释放的 native 对象。
     * 调用点（SettingsViewModel 的 importTtsModelZip / deleteTtsModel）已在 viewModelScope.launch 内，无需改。
     */
    suspend fun releaseEngine() {
        stop()
        synthMutex.withLock { engine.release() }
    }

    /** 对应来源的语音开关是否开启。 */
    private fun isEnabledFor(source: Source): Boolean = when (source) {
        Source.MAIN -> settingsManager.isTtsMainEnabled()
        Source.OVERLAY -> settingsManager.isTtsOverlayEnabled()
    }
}

// ── 长文切段（纯函数，抽顶层便于 JVM 钉，同 floatToPcm16 先例）──────────

/** 强句末标点：念起来该停顿的位置，段尾落点优先选它们（换行也算句界）。 */
private const val SENTENCE_BREAKS = "。！？；!?;\n\r…"

/** 弱停顿：单句超长（一路没有强标点）时的降级切点。 */
private const val SOFT_BREAKS = "，、：,:"

/**
 * 长文按句打包切段（[TtsManager.speakLongText] 用）：
 * 1. 整篇 ≤ [maxChars] 原样一段返回；
 * 2. 否则按强句末标点切句（**标点留在句尾**——合成停顿落在标点处才自然），贪心打包：
 *    装得下就并作同段（段数少，段间合成空隙少），装不下先发走——每段必 ≤ [maxChars]；
 * 3. 单句超长（一路没有强标点）先按弱停顿降级切，再不行按 [maxChars] 硬切（避开代理对）。
 */
internal fun splitIntoSpeakChunks(text: String, maxChars: Int): List<String> {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return emptyList()
    if (trimmed.length <= maxChars) return listOf(trimmed)

    val pending = StringBuilder()
    val pieces = mutableListOf<String>()
    for (ch in trimmed) {
        pending.append(ch)
        if (ch in SENTENCE_BREAKS) {
            pieces.add(pending.toString())
            pending.clear()
        }
    }
    if (pending.isNotEmpty()) pieces.add(pending.toString())

    val packed = StringBuilder()
    val result = mutableListOf<String>()
    for (sentence in pieces) {
        for (piece in if (sentence.length <= maxChars) listOf(sentence) else splitLongSentence(sentence, maxChars)) {
            val clean = piece.trim()
            if (clean.isEmpty()) continue
            if (packed.isNotEmpty() && packed.length + clean.length > maxChars) {
                result.add(packed.toString())
                packed.clear()
            }
            packed.append(clean)
        }
    }
    if (packed.isNotEmpty()) result.add(packed.toString())
    return result
}

/** 单句超长的兜底切分：先按弱停顿切，切完仍超长的按 [maxChars] 硬切。 */
private fun splitLongSentence(sentence: String, maxChars: Int): List<String> {
    val pending = StringBuilder()
    val pieces = mutableListOf<String>()
    for (ch in sentence) {
        pending.append(ch)
        if (ch in SOFT_BREAKS) {
            pieces.add(pending.toString())
            pending.clear()
        }
    }
    if (pending.isNotEmpty()) pieces.add(pending.toString())

    val result = mutableListOf<String>()
    for (piece in pieces) {
        if (piece.length <= maxChars) {
            result.add(piece)
            continue
        }
        var rest = piece
        while (rest.length > maxChars) {
            var cut = maxChars
            if (Character.isLowSurrogate(rest[cut])) cut -= 1
            result.add(rest.substring(0, cut))
            rest = rest.substring(cut)
        }
        if (rest.isNotEmpty()) result.add(rest)
    }
    return result
}
