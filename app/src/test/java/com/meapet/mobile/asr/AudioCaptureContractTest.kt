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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * fa-asr 步骤3 录音链路契约（纯 JVM 常量断言，防后续改动破坏 E3 实测口径）。
 * 真机采音读数见 evidence/fa-asr/2026-11-27-step2-mic-probe.md（同参数 AudioRecord 非零帧）。
 */
class AudioCaptureContractTest {

    @Test
    fun `采样率16k单声道PCM16`() {
        assertEquals(16000, AudioCapture.SAMPLE_RATE)
        assertEquals(2048, AudioCapture.READ_BLOCK)
        // 2048 样本 × 2B = 4096B = 128ms@16k（照原项目读块口径）；
        // 2048 可被下游 VAD 窗口 512 整除（4 个 VAD 窗口/块）
        assertEquals(0, AudioCapture.READ_BLOCK % 512)
    }

    @Test
    fun `缓冲32KB单次60秒排空20秒`() {
        assertEquals(32 * 1024, AudioCapture.BUFFER_BYTES)
        assertEquals(60_000L, AudioCapture.MAX_DURATION_MS)
        assertEquals(20_000L, AudioCapture.DRAIN_TIMEOUT_MS)
    }

    /**
     * 队列容量必须覆盖整段录音（asr-press-capture-first-feedback，人裁 2026-12-15）。
     * 旧值 32 块 = 4.096s < 装载实测 4.13–4.33s（loadMs=4132/4333）：采音先起、消费者还没起的那一段
     * `trySend` 必然丢块。现容量按 MAX_DURATION_MS 反推，这条断言钉的是「容量 ≥ 录满 60s 所需块数」，
     * 不是某个具体数字——改读块时长或上限时它会跟着走，改回小容量会当场红。
     */
    @Test
    fun `队列容量覆盖录满60秒所需块数`() {
        assertEquals(128L, AudioCapture.BLOCK_MS)
        val needed = (AudioCapture.MAX_DURATION_MS + AudioCapture.BLOCK_MS - 1) / AudioCapture.BLOCK_MS
        assertEquals(469L, needed)
        assertTrue(
            "队列容量 ${AudioCapture.QUEUE_CAPACITY} 块 < 录满 60s 所需 $needed 块：装载期（实测 4.1–4.3s）会丢音",
            AudioCapture.QUEUE_CAPACITY.toLong() >= needed,
        )
    }

    @Test
    fun `音频源为VOICE_COMMUNICATION`() {
        // 7 = MediaRecorder.AudioSource.VOICE_COMMUNICATION（Android SDK 实测常量值，步骤7 AEC 主路径）
        assertEquals(7, AudioCapture.AUDIO_SOURCE)
    }
}
