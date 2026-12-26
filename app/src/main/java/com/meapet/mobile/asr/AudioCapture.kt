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
 * - 缓冲 32KB、读块 4096 样本 = 128ms；
 * - 单次上限 60s；stop 后排空上限 20s；
 * - 采音线程只采不解——PCM 块经 [pcmBlocks] 流交给 VAD/引擎消费，这里不解码。
 *
 * **队列容量覆盖整段录音**（asr-press-capture-first-feedback，2026-12-15）：旧值 32 块 = 4.096s，
 * 而消费侧（VAD + 81MB Paraformer 装载，实测 loadMs=4132/4333）现在排在采音之后，
 * 装载期间没有消费者——容量比装载时间短就会 `trySend` 丢块，正是这次要修的形状。
 * 现按 [MAX_DURATION_MS] 反推容量，使"消费者还没起来"这一段不丢块（见 [QUEUE_CAPACITY] 的计算式）。
 * 顺带留一条显式丢弃口 [pollDropped]：AEC 降级=停念再录时，调用方把决策之前已入队的块一次性丢掉。
 *
 * AEC 状态：挂在**本次录音会话**的 audioSessionId 上读（[aecStatus]），不再另开一个 AudioRecord 探测——
 * 旧 `probeAec()` 会与真录并发占麦，Android 12+ 的并发采集策略下是新风险。本类只报告状态，
 * 降级到"停念再录"由调用方（步骤6）决定。
 */
class AudioCapture(
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "AudioCapture"
        const val SAMPLE_RATE = 16000
        const val READ_BLOCK = 2048          // 样本数；2048×2B=4096B=128ms@16k（照原项目读块口径）
        const val BUFFER_BYTES = 32 * 1024
        const val MAX_DURATION_MS = 60_000L
        const val DRAIN_TIMEOUT_MS = 20_000L
        const val AUDIO_SOURCE = MediaRecorder.AudioSource.VOICE_COMMUNICATION

        /** 一块 [READ_BLOCK] 样本的时长（ms@16k）＝128。 */
        const val BLOCK_MS = READ_BLOCK * 1000L / SAMPLE_RATE

        /**
         * 队列容量＝覆盖 [MAX_DURATION_MS] 所需的块数（60s / 128ms → 469）。
         * 每块 2048 样本 × 2B = 4KB，整队列上限约 1.9 MB——比"装载期丢音频"便宜得多。
         */
        const val QUEUE_CAPACITY = ((MAX_DURATION_MS + BLOCK_MS - 1) / BLOCK_MS).toInt()
    }

    private val channel = Channel<ShortArray>(QUEUE_CAPACITY)
    /** 采到的 PCM 块流（每块 [READ_BLOCK] 个样本，末块可能不足）。 */
    val pcmBlocks: Flow<ShortArray> = channel.receiveAsFlow()

    private val _recording = AtomicBoolean(false)
    val recording: Boolean get() = _recording.get()

    private var recorder: AudioRecord? = null
    private var captureJob: kotlinx.coroutines.Job? = null

    /** AEC 状态（在 [start] 成功后可读，未起录音则为 null）。 */
    data class AecStatus(val available: Boolean, val enabled: Boolean)

    @Volatile
    private var _aecStatus: AecStatus? = null
    val aecStatus: AecStatus? get() = _aecStatus

    /** 队列满被丢弃的块数（消费侧落后时如实可读，不静默）。 */
    @Volatile
    var droppedBlocks: Int = 0
        private set

    /**
     * 显式取走队首一块（不用消费者那条 [pcmBlocks] 流）。
     * 用途：AEC 降级"停念再录"时，把决策之前已入队、可能含 TTS 输出的块一次性丢掉。
     * @return 块样本，或 null = 队列已空。
     */
    fun pollDropped(): ShortArray? {
        val r = channel.tryReceive()
        return if (r.isSuccess) r.getOrNull() else null
    }

    /**
     * 开始录音。重复调用无效（已在录音则忽略）。
     * AEC 状态在本会话的 audioSessionId 上读，成功后写入 [aecStatus]。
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
        // M 迁移（12-26）：采音真正起来 → 向保活机器发布录音态（机器据此给 startForeground 挂
        // microphone 类型；Android 12/13+ 无 microphone 前台服务时 AudioRecord 静默喂全零帧）。
        RecordingActiveBridge.publish(true)
        // AEC 状态挂在本次会话上读（不再另开 AudioRecord 探测）：available=系统支持，enabled=默认生效
        val available = android.media.audiofx.AcousticEchoCanceler.isAvailable()
        _aecStatus = if (!available) {
            AecStatus(false, false)
        } else {
            try {
                val aec = android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId)
                AecStatus(true, aec?.enabled == true).also { aec?.release() }
            } catch (t: Throwable) {
                Log.w(TAG, "AEC 状态读取失败", t)
                AecStatus(available, false)
            }
        }
        Log.i(TAG, "AEC status=$available/${_aecStatus?.enabled}")
        val startAt = System.currentTimeMillis()
        captureJob = scope.launch(Dispatchers.IO) {
            val buf = ShortArray(READ_BLOCK)
            // 反证 5 观测面（pet-keepalive M 迁移 12-26，DEBUG）：首 8 块（≈1s）振幅探针——
            // 零帧坑（后台录音无 microphone 前台类型时 AudioRecord 静默喂全零、不报错）的判定
            // 读数：types 读数只证豁免声明到位，振幅才证采到的声音是真的。
            val probeMaxAbs = MutableList<Int>(8) { 0 }
            var probeBlocks = 0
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
                    if (com.meapet.mobile.BuildConfig.DEBUG && probeBlocks < probeMaxAbs.size) {
                        probeMaxAbs[probeBlocks++] = block.maxOf { kotlin.math.abs(it.toInt()) }
                        if (probeBlocks == probeMaxAbs.size) {
                            Log.i(TAG, "振幅探针(首${probeMaxAbs.size}块≈1s) maxAbs=${probeMaxAbs.max()} 各块=$probeMaxAbs")
                        }
                    }
                    // 队列容量覆盖 MAX_DURATION_MS（见 QUEUE_CAPACITY）；万一仍满，计数并如实出声，
                    // 不再静默丢块——丢块就是"按住的音频没进来"那种事故的可见读数。
                    if (channel.trySend(block).isFailure) {
                        droppedBlocks++
                        Log.w(TAG, "队列满，丢弃 1 块（累计 $droppedBlocks）")
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "采音线程异常", t)
            } finally {
                rec.release()
                if (recorder === rec) recorder = null
                _recording.set(false)
                channel.close()
                // 采音收尾（自然结束或 stop 取消，finally 都执行）→ 桥退位，机器 types 里的 microphone 一并退。
                RecordingActiveBridge.publish(false)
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
