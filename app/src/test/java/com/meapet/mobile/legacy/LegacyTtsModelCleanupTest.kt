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

import com.meapet.mobile.legacy.steps.LegacyTtsModelCleanup
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import java.io.File

class LegacyTtsModelCleanupTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val settingsManager: SettingsManager = mock()
    private val step = LegacyTtsModelCleanup()

    private fun context(dir: File) = LegacyMigrationContext(dir, settingsManager)

    @Test
    fun `旧版四模块模型会被整目录清理并置命中标记`() = runBlocking {
        val dir = tmp.newFolder("tts_model")
        listOf("enc_p.onnx", "dp.onnx", "flow.onnx", "dec.onnx").forEach {
            File(dir, it).writeBytes(ByteArray(8))
        }
        val ctx = context(dir)

        step.migrate(ctx)

        assertFalse(dir.exists())
        assertTrue(ctx.ttsLegacyDetected)
    }

    @Test
    fun `新模型目录不受影响且不置命中标记`() = runBlocking {
        val dir = tmp.newFolder("tts_model")
        File(dir, "model.onnx").writeBytes(ByteArray(8))
        File(dir, "fsts").mkdirs()
        File(dir, "fsts/phone.fst").writeBytes(ByteArray(8))
        val ctx = context(dir)

        step.migrate(ctx)

        assertTrue(File(dir, "model.onnx").exists())
        assertTrue(File(dir, "fsts/phone.fst").exists())
        assertFalse(ctx.ttsLegacyDetected)
    }

    @Test
    fun `迁移幂等 - 第二次执行不抛异常`() = runBlocking {
        val dir = tmp.newFolder("tts_model")
        File(dir, "enc_p.onnx").writeBytes(ByteArray(8))
        val ctx = context(dir)

        step.migrate(ctx)
        step.migrate(ctx)

        assertFalse(dir.exists())
        assertTrue(ctx.ttsLegacyDetected)
    }
}
