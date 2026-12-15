/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.asr

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * fa-asr 步骤6：端侧语音输入的编排层（串 AudioCapture → VadSegmenter → AsrEngine）。
 *
 * **采音先于模型装载**（asr-press-capture-first-feedback，人裁 2026-12-15）：
 * 旧流程是「建 VAD/引擎 → warmUp → 开录音」，而 Paraformer 是 `model.int8.onnx`
 * **81,828,675 B、按次装载**（本类每轮 new + close，无常驻），实测 `loadMs=4132` / `4333`
 * （真机读数 `evidence/asr-press-capture-first-feedback/2026-12-15-capture-order-logcat.md`）。
 * 旧顺序下用户按住的那 4 秒里 `AudioRecord` 还没开——读数 `录音启动` 到 `收到 stop` 只差 8ms、
 * `采音流结束：共 0 块，实时段 0`，即**按住的音频整段丢失**，界面上也没有任何反馈。
 * 现流程：按下即开录并立刻发 [State.Listening]，装载排在采音之后，
 * 装载期间到达的 PCM 块由 [AudioCapture] 的 Channel 兜住（容量覆盖 60s 上限），装载完按序回喂 VAD。
 *
 * 流程：
 * 1. start：开录音 → 发 Listening（在调用方线程同步发，第一帧就刷 UI）；
 * 2. 会话协程（[Dispatchers.Default]）：读本次录音会话的 AEC 状态（[AudioCapture.aecStatus]，
 *    可用且默认 enabled → 主路径边念边录；否则降级=停念再录，调 [onStopSpeech] 并丢掉决策前
 *    已入队的块）→ 建 VAD/引擎 → warmUp → 按序消费 PCM 块喂 VAD → pop 出语音段 → AsrEngine.recognize；
 * 3. 每段识别文本回调 [onSegment]（调用方决定插入/发送）；
 *    stop：发 [State.Recognizing]（松手后到出字之前，占位文案随之变「识别中」）→ 停录音
 *    → VAD flush → 抽干剩余段。
 *
 * **线程**：会话协程跑在 `Dispatchers.Default`（旧实现跑在调用方给的 Main 上，那 4 秒连视觉刷新
 * 都发不出去）。引擎/VAD 的建、用、释仍在这**同一协程内串行**（避 native use-after-free，
 * fa-asr 步骤5 的裁定）——换 dispatcher 不等于并发。回调（[onSegment]/[onState]）经 [callbackScope]
 * 派发，调用方传自己的主线程作用域，View/Compose 侧照旧可直接更新。
 */
class AsrController(
    private val scope: CoroutineScope,
    /** 回调派发作用域：调用方给主线程（lifecycleScope / serviceScope），UI 侧才能直接改 View/Compose。 */
    private val callbackScope: CoroutineScope,
    private val modelDirPath: String,
    private val onSegment: (String) -> Unit,
    /** AEC 不可用时的降级动作：停 TTS 输出（停念再录）。返回 true = 已停可继续。 */
    private val onStopSpeech: () -> Boolean = { true },
    private val onState: (State) -> Unit = {},
) {
    companion object {
        private const val TAG = "AsrController"
        /**
         * 松手后等收尾的上限。装载（VAD + `model.int8.onnx` 81,828,675 B + warmUp，实测
         * loadMs=4132/4333）现在落在这段窗口里，加上多段解码，旧值 8s 会在慢机上误杀正常收尾。
         */
        internal const val SETTLE_TIMEOUT_MS = 20_000L
    }

    sealed interface State {
        data object Idle : State
        data object Listening : State        // 正在采音
        data object Recognizing : State      // 正在解码
        data class Error(val message: String) : State
    }

    private val _active = AtomicBoolean(false)
    val active: Boolean get() = _active.get()
    /** 本轮是否走了 AEC 降级（停念再录）——供 UI 提示。 */
    @Volatile var aecFallback: Boolean = false
        private set

    private var job: Job? = null
    private var capture: AudioCapture? = null

    /**
     * 按下即采音：`AudioRecord` 与采音线程立刻起，[State.Listening] 在调用方线程同步发出——
     * 第一帧就能刷 UI（占位文案随之变「正在录音」）。模型装载排在 [Dispatchers.Default] 的会话协程里。
     *
     * @return true = 已开始采音；false = 录音起不来（权限/音频源），已发 [State.Error]。
     */
    fun start(): Boolean {
        if (!_active.compareAndSet(false, true)) return true
        aecFallback = false
        val cap = AudioCapture(scope)
        if (!cap.start()) {
            // 采音失败：不留半开态（capture 不记账、active 复位），调用方与 UI 都回到未录音
            _active.set(false)
            Log.e(TAG, "录音启动失败（按下即采音这一路没起来）")
            onState(State.Error("录音启动失败"))
            return false
        }
        capture = cap
        onState(State.Listening)
        Log.i(TAG, "ASR 按下即采音（VAD/引擎装载排在会话协程里）")

        job = scope.launch(Dispatchers.Default) {
            var vad: VadSegmenter? = null
            var engine: AsrEngine? = null
            try {
                // AEC 降级决策：读**本次录音会话**上的 AEC 状态（AudioCapture.aecStatus，
                // 不再另开一个 AudioRecord 去探测——旧 probeAec 与真录并发，在 Android 12+
                // 的麦克风并发采集策略下是新风险）。降级=停念再录。
                val aec = cap.aecStatus
                aecFallback = !(aec?.available == true && aec.enabled == true)
                if (aecFallback) {
                    Log.w(TAG, "AEC 不可用/未启用，降级停念再录")
                    onStopSpeech()
                    // 决策点之前已入队的块可能含 TTS 输出：一次性丢弃，让"停念再录"与旧口径等价
                    // （旧实现是先探 AEC 再开麦，那些块根本不会进队）。
                    var dropped = 0
                    while (cap.pollDropped() != null) dropped++
                    if (dropped > 0) Log.i(TAG, "停念再录：丢弃决策前已入队的 $dropped 块")
                }

                vad = VadSegmenter("$modelDirPath/${AsrModelManager.VAD_MODEL}")
                engine = AsrEngine(modelDirPath)
                engine.warmUp()

                // 装载期间到达的块仍在 Channel 里（容量覆盖 60s 上限），这里按序接着喂
                var blockCount = 0
                var liveSegCount = 0
                cap.pcmBlocks.cancellable().collect { pcm ->
                    blockCount++
                    vad.acceptWaveform(pcm)
                    while (true) {
                        val seg = vad.pop() ?: break
                        liveSegCount++
                        emitState(State.Recognizing)
                        // Sherpa SpeechSegment 自带 samples（VAD 已切好段，含跨块累积），直接识别
                        val text = engine.recognize(seg.samples)
                        Log.i(TAG, "实时段#$liveSegCount samples=${seg.samples.size} 文本='$text'")
                        if (text.isNotBlank()) emitSegment(text)
                        emitState(State.Listening)
                    }
                }
                Log.i(TAG, "采音流结束：共 $blockCount 块，实时段 $liveSegCount")
            } catch (e: kotlinx.coroutines.CancellationException) {
                Log.d(TAG, "ASR 取消")
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "ASR 失败", e)
                emitState(State.Error(e.message ?: "语音识别失败"))
            } finally {
                // 收尾=停→flush→抽干（flush 必做）
                capture?.stop()
                vad?.flush()
                var tailSegCount = 0
                while (true) {
                    val seg = vad?.pop() ?: break
                    tailSegCount++
                    val text = engine?.recognize(seg.samples) ?: ""
                    Log.i(TAG, "收尾段#$tailSegCount samples=${seg.samples.size} 文本='$text'")
                    if (text.isNotBlank()) emitSegment(text)
                }
                Log.i(TAG, "收尾完成：flush 后抽干 $tailSegCount 段")
                engine?.close()
                vad?.close()
                capture = null
                _active.set(false)
                emitState(State.Idle)
                Log.d(TAG, "ASR 收摊")
            }
        }
        return true
    }

    /**
     * 松开录音键：发 [State.Recognizing]（松手到出字之前，占位文案变「识别中」）→ 停采音
     * → channel 关闭让 collect 自然结束 → finally 里 flush+抽干+识别。
     *
     * 坑（2026-11-27 真机"录完没反应"）：早期实现直接 job?.cancel()，
     * CancellationException 走 catch→throw，finally 里的 onSegment→sendFromOverlay
     * 的 serviceScope.launch 在取消态下不可靠 → 识别文本丢了。改为不 cancel，
     * 靠 AudioCapture.stop() 的 channel.close() 让 collect 正常收尾；另加超时兜底防真卡死。
     */
    fun stop() {
        if (!_active.get()) return
        Log.d(TAG, "收到 stop，停采音等收尾")
        emitState(State.Recognizing)
        capture?.stop()   // 关闭 channel → collect 自然结束 → finally 执行 flush+抽干
        // 超时兜底：若还没收摊（native 卡死等）强制取消。20s 而不是旧的 8s——
        // 装载现在落在这段收尾窗口里（实测 4.1–4.3s）+ 多段解码，8s 会在慢机上误杀正常收尾。
        scope.launch {
            kotlinx.coroutines.delay(SETTLE_TIMEOUT_MS)
            if (_active.get()) {
                Log.w(TAG, "收尾超时，强制取消")
                job?.cancel()
                job = null
            }
        }
    }

    /** 会话协程里的状态回调要回到调用方给的作用域（View/Compose 才能直接更新）。 */
    private fun emitState(state: State) {
        callbackScope.launch { onState(state) }
    }

    private fun emitSegment(text: String) {
        callbackScope.launch { onSegment(text) }
    }
}
