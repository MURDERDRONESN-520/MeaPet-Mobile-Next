package com.meapet.mobile.tts

import android.util.Log
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.tts.audio.TtsAudioPlayer
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.tts.g2p.TtsLanguage
import com.meapet.mobile.tts.model.TtsModelManager
import com.meapet.mobile.tts.model.TtsModelState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * TTS 门面：开关判断 + 整段合成播放。
 *
 * 主界面与悬浮窗两路 LLM 回复都汇聚到这里：[speak] 先查对应开关与模型就绪，
 * 满足则把整段回复一次性合成后播放。新回复到达时取消上一段（旧话不念完）。
 *
 * 语种策略（i18n L5-F/L5-G）：中文走 VITS，英文走 Supertonic（英文包就绪时）；日文无引擎、
 * 诚实跳过——不拿其他语种的引擎冒充。整段一次合成（不分句、不并行）。
 */
class TtsManager(
    private val settingsManager: SettingsManager,
    private val modelManager: TtsModelManager,
    private val synthesizer: TtsSynthesizer,
    private val player: TtsAudioPlayer,
    private val scope: CoroutineScope,
    /** AI 会话语种提供者（每次 speak 现取，切语言即时生效；i18n L5-F）。 */
    private val language: () -> AiLanguage = { AiLanguage.ZH }
) {
    companion object {
        private const val TAG = "TtsManager"

        /**
         * 单次合成的最大字符数。超长回复一次性合成会让 attn 矩阵（yLengths×tX 个 Float）
         * 膨胀到数百 MB 致 OOM，故超出后截断朗读（尾部不念，不影响文字显示）。
         */
        private const val MAX_SYNTH_CHARS = 200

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

    /**
     * speak 序号（原子递增）。合成完成后 [play] 前校验自己仍是最新：
     * `currentJob?.cancel()` 是协作式取消，挡不住正在 ONNX native 推理（无挂起点）的
     * 旧协程——它会照常走完合成。无此校验时，旧消息的协程可能在合成完成后
     * 盖过新消息（冲掉新段的播放），表现为"最新回复无声"。
     */
    private val speakSeq = AtomicInteger(0)

    /**
     * 朗读一条助手回复。开关关闭 / 会话静音 / 模型未就绪时静默跳过（不影响文字显示）。
     *
     * @param message 助手消息（content 已剥协议块）
     * @param source 触发来源（决定用哪个开关）
     */
    fun speak(message: ChatMessage, source: Source) {
        Log.d(TAG, "speak(source=$source) 进入，content='${message.content.trim().take(30)}'")
        if (!isEnabledFor(source)) {
            Log.d(TAG, "speak: 开关关闭（$source），跳过朗读")
            return
        }
        if (_sessionMuted.value) {
            Log.d(TAG, "本次会话已静音，跳过朗读")
            return
        }
        val lang = TtsLanguage.fromAi(language())
        when {
            lang == TtsLanguage.JA -> {
                Log.i(TAG, "日文无 TTS 引擎，不朗读（不回落中文）")
                return
            }
            lang == TtsLanguage.EN && !modelManager.isEnglishModelReady() -> {
                Log.d(TAG, "英文模型包未就绪（需 supertonic/ 七件），跳过朗读")
                return
            }
            lang == TtsLanguage.ZH && modelManager.state.value != TtsModelState.Ready -> {
                Log.d(TAG, "中文模型未就绪（state=${modelManager.state.value}），跳过朗读")
                return
            }
            else -> {}
        }
        var text = message.content.trim()
        if (text.isEmpty()) {
            Log.d(TAG, "speak: content 空白，跳过")
            return
        }
        // 超长截断：防止 attn 矩阵随文本长度平方膨胀致 OOM（见 MAX_SYNTH_CHARS）
        if (text.length > MAX_SYNTH_CHARS) {
            Log.w(TAG, "文本超长（${text.length} 字），截断为前 $MAX_SYNTH_CHARS 字朗读")
            text = text.substring(0, MAX_SYNTH_CHARS)
        }

        val lengthScale = settingsManager.getTtsLengthScale().toFloat()

        // 抢占最新发言权（见 speakSeq 字段注释）
        val mySeq = speakSeq.incrementAndGet()

        // 打断上一段：取消合成 + 停止播放；同时复位播放中标记（新段合成期间不亮，
        // 喇叭图标只在真正出声时变亮——见下方 play 前置位）
        currentJob?.cancel()
        Log.d(TAG, "speak: 已取消上一段 currentJob，调用 player.stop()")
        player.stop()
        _isPlaying.value = false

        // 合成放 IO 线程池：首次 G2P 要读两个大词典（IO 密集），ONNX 推理走 native 计算，
        // 都不应挤占 Dispatchers.Default（它还承载其他协程）。IO 池弹性更大。
        currentJob = scope.launch(Dispatchers.IO) {
            try {
                Log.d(TAG, "speak: 开始合成 '${text.take(20)}' (${text.length} 字, lenScale=$lengthScale)")
                val audio = synthesizer.synthesize(
                    text, lang,
                    config = TtsSynthesizer.Companion.SynthesisConfig(lengthScale = lengthScale)
                )
                Log.d(TAG, "speak: 合成完成，audio=${audio.size} 样本")
                // 合成期间可能有更新的 speak/stop（cancel 对 native 推理无效）：
                // 已过期则丢弃本段，不播放、不碰播放状态
                if (mySeq != speakSeq.get()) {
                    Log.w(TAG, "speak: 合成完成但已有更新的 speak/stop（seq=$mySeq → ${speakSeq.get()}），丢弃本段")
                    return@launch
                }
                if (audio.isNotEmpty()) {
                    // 真正开始播放前才亮（合成 / 排队阶段喇叭保持熄灭）
                    _isPlaying.value = true
                    onPlaybackStart?.invoke()   // 互斥：停掉未完的触摸语音
                    // 中英采样率不同（22050 / 44100），播放器按语种采样率建 track
                    player.play(audio, synthesizer.sampleRateFor(lang))   // 播完经 onPlaybackComplete 解除 isPlaying
                } else {
                    Log.w(TAG, "speak: 合成为空数组，静默跳过（无声！）")
                    _isPlaying.value = false
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                Log.d(TAG, "speak: 合成被取消（上一段被打断）")
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "合成失败: $text", e)
                // 仅当自己仍是最新 speak 才复位播放状态，避免旧协程的失败误清新段的 isPlaying
                if (mySeq == speakSeq.get()) _isPlaying.value = false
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

    /** 释放播放器与推理资源。 */
    fun release() {
        stop()
        player.release()
    }

    /**
     * 删除模型前调用：停止播放/合成并关闭底层 ONNX session（73MB+ native 内存）。
     * 之后若重新下载模型，引擎会在下次合成时按新模型懒加载重建 session。
     */
    fun releaseEngine() {
        stop()
        synthesizer.closeEngine()
    }

    /** 对应来源的语音开关是否开启。 */
    private fun isEnabledFor(source: Source): Boolean = when (source) {
        Source.MAIN -> settingsManager.isTtsMainEnabled()
        Source.OVERLAY -> settingsManager.isTtsOverlayEnabled()
    }
}
