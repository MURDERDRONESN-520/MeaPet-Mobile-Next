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
    fun `缓冲32KB队列32单次60秒排空20秒`() {
        assertEquals(32 * 1024, AudioCapture.BUFFER_BYTES)
        assertEquals(32, AudioCapture.QUEUE_CAPACITY)
        assertEquals(60_000L, AudioCapture.MAX_DURATION_MS)
        assertEquals(20_000L, AudioCapture.DRAIN_TIMEOUT_MS)
    }

    @Test
    fun `音频源为VOICE_COMMUNICATION`() {
        // 7 = MediaRecorder.AudioSource.VOICE_COMMUNICATION（Android SDK 实测常量值，步骤7 AEC 主路径）
        assertEquals(7, AudioCapture.AUDIO_SOURCE)
    }
}
