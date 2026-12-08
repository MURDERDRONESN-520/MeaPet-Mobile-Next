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

package com.meapet.mobile.legacy

import com.meapet.mobile.legacy.steps.LegacyTtsNativeLibCleanup
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import java.io.File

class LegacyTtsNativeLibCleanupTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val settingsManager: SettingsManager = mock()
    private val step = LegacyTtsNativeLibCleanup()

    private fun context(dir: File) = LegacyMigrationContext(dir, settingsManager)

    @Test
    fun `旧版 native 库目录会被删除并置命中标记`() = runBlocking {
        val dir = tmp.newFolder("tts_model")
        val abiDir = File(dir, "lib/x86").apply { mkdirs() }
        File(abiDir, "libonnxruntime.so").writeBytes(ByteArray(8))
        val ctx = context(dir)

        step.migrate(ctx)

        assertFalse(File(dir, "lib").exists())
        assertTrue(ctx.ttsLegacyDetected)
    }

    @Test
    fun `没有 lib 目录时不置命中标记`() = runBlocking {
        val dir = tmp.newFolder("tts_model")
        File(dir, "model.onnx").writeBytes(ByteArray(8))
        val ctx = context(dir)

        step.migrate(ctx)

        assertFalse(ctx.ttsLegacyDetected)
        assertTrue(File(dir, "model.onnx").exists())
    }
}
