/*
 * Copyright (c) 2026 llz121517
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

package com.meapet.mobile.tts.engine

import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/** 证明 sherpa-onnx AAR 已进入单测 classpath，且关键数据类签名与计划一致。 */
class SherpaDependencyTest {

    @Test
    fun `sherpa 配置类可构造且字段可读`() {
        val vits = OfflineTtsVitsModelConfig(
            model = "/tmp/model.onnx",
            lexicon = "/tmp/lexicon.txt",
            tokens = "/tmp/tokens.txt",
            noiseScale = 0.55f,
            noiseScaleW = 0.7f,
        )
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(vits = vits, numThreads = 2, debug = false, provider = "cpu"),
            ruleFsts = "/tmp/phone.fst,/tmp/date.fst,/tmp/number.fst",
            maxNumSentences = 1,
        )

        assertEquals("/tmp/model.onnx", config.model.vits.model)
        assertEquals(0.55f, config.model.vits.noiseScale, 1e-6f)
        assertEquals("/tmp/phone.fst,/tmp/date.fst,/tmp/number.fst", config.ruleFsts)
        assertEquals(1, config.maxNumSentences)
    }
}
