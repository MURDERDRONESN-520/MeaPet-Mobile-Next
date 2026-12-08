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

                var blockCount = 0
                var liveSegCount = 0
                cap.pcmBlocks.cancellable().collect { pcm ->
                    blockCount++
                    vad.acceptWaveform(pcm)
                    while (true) {
                        val seg = vad.pop() ?: break
                        liveSegCount++
                        onState(State.Recognizing)
                        // Sherpa SpeechSegment 自带 samples（VAD 已切好段，含跨块累积），直接识别
                        val text = engine.recognize(seg.samples)
                        Log.i(TAG, "实时段#$liveSegCount samples=${seg.samples.size} 文本='$text'")
                        if (text.isNotBlank()) onSegment(text)
                        onState(State.Listening)
                    }
                }
                Log.i(TAG, "采音流结束：共 $blockCount 块，实时段 $liveSegCount")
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
                var tailSegCount = 0
                while (true) {
                    val seg = vad?.pop() ?: break
                    tailSegCount++
                    val text = engine?.recognize(seg.samples) ?: ""
                    Log.i(TAG, "收尾段#$tailSegCount samples=${seg.samples.size} 文本='$text'")
                    if (text.isNotBlank()) onSegment(text)
                }
                Log.i(TAG, "收尾完成：flush 后抽干 $tailSegCount 段")
                engine?.close()
                vad?.close()
                capture = null
                _active.set(false)
                onState(State.Idle)
                Log.d(TAG, "ASR 收摊")
            }
        }
    }

    /**
     * 松开录音键：停采音 → channel 关闭让 collect 自然结束 → finally 里 flush+抽干+识别。
     *
     * 坑（2026-11-27 真机"录完没反应"）：早期实现直接 job?.cancel()，
     * CancellationException 走 catch→throw，finally 里的 onSegment→sendFromOverlay
     * 的 serviceScope.launch 在取消态下不可靠 → 识别文本丢了。改为不 cancel，
     * 靠 AudioCapture.stop() 的 channel.close() 让 collect 正常收尾；另加超时兜底防真卡死。
     */
    fun stop() {
        if (!_active.get()) return
        Log.d(TAG, "收到 stop，停采音等收尾")
        capture?.stop()   // 关闭 channel → collect 自然结束 → finally 执行 flush+抽干
        // 超时兜底：若 8s 还没收摊（native 卡死等），强制取消
        scope.launch {
            kotlinx.coroutines.delay(8_000L)
            if (_active.get()) {
                Log.w(TAG, "收尾超时，强制取消")
                job?.cancel()
                job = null
            }
        }
    }
}
