package com.meapet.mobile.asr

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * fa-asr 步骤6：端侧语音输入的编排层（串 AudioCapture → VadSegmenter → AsrEngine）。
 *
 * 流程：
 * 1. AEC 自检（[AudioCapture.probeAec]）：可用且默认 enabled → 主路径（边念边录）；
 *    否则降级=停念再录（调 [onStopSpeech] 停 TTS 后再采，调用方实现）。
 * 2. start：建 VAD/引擎 → 开录音 → 收集 PCM 块喂 VAD → pop 出语音段 → AsrEngine.recognize。
 * 3. 每段识别文本回调 [onSegment]（调用方决定插入/发送）；stop：停录音 → VAD flush → 抽干剩余段。
 *
 * **线程**：引擎/VAD 的建与释都在 [scope] 的同一协程里（避 native use-after-free）。
 */
class AsrController(
    private val scope: CoroutineScope,
    private val modelDirPath: String,
    private val onSegment: (String) -> Unit,
    /** AEC 不可用时的降级动作：停 TTS 输出（停念再录）。返回 true = 已停可继续。 */
    private val onStopSpeech: () -> Boolean = { true },
    private val onState: (State) -> Unit = {},
) {
    companion object {
        private const val TAG = "AsrController"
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

    fun start() {
        if (!_active.compareAndSet(false, true)) return
        job = scope.launch {
            var vad: VadSegmenter? = null
            var engine: AsrEngine? = null
            try {
                // AEC 自检 → 主路径或降级
                val aec = AudioCapture(scope).probeAec()
                aecFallback = !(aec.available && aec.enabled)
                if (aecFallback) {
                    Log.w(TAG, "AEC 不可用/未启用，降级停念再录")
                    onStopSpeech()
                }
                vad = VadSegmenter("$modelDirPath/${AsrModelManager.VAD_MODEL}")
                engine = AsrEngine(modelDirPath)
                engine.warmUp()

                val cap = AudioCapture(scope)
                capture = cap
                if (!cap.start()) throw IllegalStateException("录音启动失败")
                onState(State.Listening)
                Log.i(TAG, "ASR 开始采音")

                cap.pcmBlocks.cancellable().collect { pcm ->
                    vad.acceptWaveform(pcm)
                    while (true) {
                        val seg = vad.pop() ?: break
                        onState(State.Recognizing)
                        // Sherpa SpeechSegment 自带 samples（VAD 已切好段，含跨块累积），直接识别
                        val text = engine.recognize(seg.samples)
                        if (text.isNotBlank()) onSegment(text)
                        onState(State.Listening)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                Log.d(TAG, "ASR 取消")
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "ASR 失败", e)
                onState(State.Error(e.message ?: "语音识别失败"))
            } finally {
                // 收尾=停→flush→抽干（flush 必做）
                capture?.stop()
                vad?.flush()
                while (true) {
                    val seg = vad?.pop() ?: break
                    val text = engine?.recognize(seg.samples) ?: ""
                    if (text.isNotBlank()) onSegment(text)
                }
                engine?.close()
                vad?.close()
                capture = null
                _active.set(false)
                onState(State.Idle)
                Log.d(TAG, "ASR 收摊")
            }
        }
    }

    fun stop() {
        capture?.stop()
        job?.cancel()
        job = null
    }
}
