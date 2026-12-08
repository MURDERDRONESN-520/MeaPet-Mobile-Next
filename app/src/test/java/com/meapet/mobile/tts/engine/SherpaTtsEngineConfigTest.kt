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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SherpaTtsEngineConfigTest {

    @Test
    fun `配置路径为绝对路径且采样率无关`() {
        val dir = File("C:/tmp/tts_model")
        val config = buildSherpaTtsConfig(dir)
        val vits = config.model.vits

        assertEquals(File(dir, "model.onnx").absolutePath, vits.model)
        assertEquals(File(dir, "lexicon.txt").absolutePath, vits.lexicon)
        assertEquals(File(dir, "tokens.txt").absolutePath, vits.tokens)
        assertEquals(0.55f, vits.noiseScale, 1e-6f)
        assertEquals(0.7f, vits.noiseScaleW, 1e-6f)
        assertEquals(1, config.maxNumSentences)
        assertEquals(2, config.model.numThreads)
        assertEquals("cpu", config.model.provider)
    }

    @Test
    fun `ruleFsts 顺序固定 phone date number`() {
        val dir = File("C:/tmp/tts_model")
        val paths = buildSherpaTtsConfig(dir).ruleFsts.split(",")
        assertEquals(3, paths.size)
        assertTrue(paths[0].endsWith("fsts\\phone.fst") || paths[0].endsWith("fsts/phone.fst"))
        assertTrue(paths[1].endsWith("date.fst"))
        assertTrue(paths[2].endsWith("number.fst"))
    }
}
