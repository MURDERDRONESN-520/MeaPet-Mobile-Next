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
 * fa-asr 步骤4 VAD 契约（纯 JVM 常量断言，钉 FloatingAssistant E2 实测口径）。
 * 真机切段/flush() 读数见 reference/asr-model-selection/2026-11-27-floatingassistant-selection.md
 * （vad-offline-2026-10-26：末窗后 isSpeechDetected=true 只有 flush 出最后一句，6/6 条）。
 */
class VadSegmenterContractTest {

    @Test
    fun `窗口512样本32ms可被录音块整除`() {
        assertEquals(512, VadSegmenter.WINDOW)
        assertEquals(0, AudioCapture.READ_BLOCK % VadSegmenter.WINDOW)
        // 512 样本 @16k = 32ms
        assertEquals(32, VadSegmenter.WINDOW * 1000 / AudioCapture.SAMPLE_RATE)
    }

    @Test
    fun `阈值与时长参数钉死`() {
        assertEquals(0.5f, VadSegmenter.THRESHOLD)
        assertEquals(0.25f, VadSegmenter.MIN_SPEECH)
        assertEquals(1.0f, VadSegmenter.MIN_SILENCE)
    }
}
