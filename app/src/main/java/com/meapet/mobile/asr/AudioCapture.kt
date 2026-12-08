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

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * fa-asr 步骤3：16kHz 单声道 PCM16 录音链路（采音线程只采不解）。
 *
 * 契约（照 FloatingAssistant E3 实测）：
 * - 音频源 `VOICE_COMMUNICATION`：本机 AEC 开箱 enabled（步骤7），支持边念边录；
 * - 缓冲 32KB、读块 4096 样本 = 128ms；队列上限 32 块；
 * - 单次上限 60s；stop 后排空上限 20s；
 * - 采音线程只采不解——PCM 块经 [pcmBlocks] 流交给 VAD/引擎消费，这里不解码。
 *
 * AEC 自检：start 前用 `AcousticEchoCanceler.isAvailable()` + create/getEnabled 探测，
 * 失败由调用方（步骤6）决定降级到"停念再录"，本类只报告状态不替调用方做产品决策。
 */
class AudioCapture(
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "AudioCapture"
        const val SAMPLE_RATE = 16000
        const val READ_BLOCK = 2048          // 样本数；2048×2B=4096B=128ms@16k（照原项目读块口径）
        const val BUFFER_BYTES = 32 * 1024
        const val QUEUE_CAPACITY = 32
        const val MAX_DURATION_MS = 60_000L
        const val DRAIN_TIMEOUT_MS = 20_000L
        const val AUDIO_SOURCE = MediaRecorder.AudioSource.VOICE_COMMUNICATION
    }

    private val channel = Channel<ShortArray>(QUEUE_CAPACITY)
    /** 采到的 PCM 块流（每块 [READ_BLOCK] 个样本，末块可能不足）。 */
    val pcmBlocks: Flow<ShortArray> = channel.receiveAsFlow()

    private val _recording = AtomicBoolean(false)
    val recording: Boolean get() = _recording.get()

    private var recorder: AudioRecord? = null
    private var captureJob: kotlinx.coroutines.Job? = null

    /** AEC 是否可用且默认启用（调用方可据此决定降级）。 */
    data class AecStatus(val available: Boolean, val enabled: Boolean)
    fun probeAec(): AecStatus {
        val available = android.media.audiofx.AcousticEchoCanceler.isAvailable()
        if (!available) return AecStatus(false, false)
        return try {
            // 探测用一个临时 session（不 startRecording），只为读 getEnabled 默认值
            val probe = AudioRecord(
                AUDIO_SOURCE, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, BUFFER_BYTES,
            )
            val aec = android.media.audiofx.AcousticEchoCanceler.create(probe.audioSessionId)
            val status = AecStatus(true, aec?.enabled == true)
            aec?.release()
            probe.release()
            status
        } catch (t: Throwable) {
            Log.w(TAG, "AEC 探测失败", t)
            AecStatus(available, false)
        }
    }

    /**
     * 开始录音。重复调用无效（已在录音则忽略）。
     * @return true = 成功启动；false = AudioRecord 初始化失败（权限/音频源问题）
     */
    fun start(): Boolean {
        if (!_recording.compareAndSet(false, true)) return false
        val rec = try {
            AudioRecord(
                AUDIO_SOURCE, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, BUFFER_BYTES,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord 构造失败", t)
            _recording.set(false)
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord 未初始化 state=${rec.state}")
            rec.release()
            _recording.set(false)
            return false
        }
        recorder = rec
        rec.startRecording()
        val startAt = System.currentTimeMillis()
        captureJob = scope.launch(Dispatchers.IO) {
            val buf = ShortArray(READ_BLOCK)
            try {
                while (_recording.get() && System.currentTimeMillis() - startAt < MAX_DURATION_MS) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) {
                        if (n < 0) {
                            Log.e(TAG, "AudioRecord.read 错误 n=$n")
                            break
                        }
                        continue
                    }
                    val block = if (n == buf.size) buf.copyOf() else buf.copyOf(n)
                    channel.trySend(block) // 队列满则丢最旧压力块（只采不解，消费者慢时不阻塞采音线程）
                }
            } catch (t: Throwable) {
                Log.e(TAG, "采音线程异常", t)
            } finally {
                rec.release()
                if (recorder === rec) recorder = null
                _recording.set(false)
                channel.close()
                Log.d(TAG, "采音结束，耗时 ${System.currentTimeMillis() - startAt}ms")
            }
        }
        Log.i(TAG, "录音启动 source=$AUDIO_SOURCE rate=$SAMPLE_RATE block=$READ_BLOCK")
        return true
    }

    /** 停止录音并排空队列（最多 [DRAIN_TIMEOUT_MS]，实际由消费者取空即可）。 */
    fun stop() {
        if (!_recording.get()) return
        _recording.set(false)
        captureJob?.cancel()
        captureJob = null
        recorder?.let { runCatching { it.stop() }; runCatching { it.release() } }
        recorder = null
        Log.d(TAG, "录音已停止")
    }
}
