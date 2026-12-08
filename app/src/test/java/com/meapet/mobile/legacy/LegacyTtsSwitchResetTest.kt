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

import com.meapet.mobile.legacy.steps.LegacyTtsSwitchReset
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verifyBlocking
import java.io.File

class LegacyTtsSwitchResetTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val settingsManager: SettingsManager = mock()
    private val step = LegacyTtsSwitchReset()

    private fun context(legacyDetected: Boolean): LegacyMigrationContext {
        val dir = tmp.newFolder()
        return LegacyMigrationContext(dir, settingsManager).apply {
            ttsLegacyDetected = legacyDetected
        }
    }

    @Test
    fun `命中旧版残留时两个语音开关都置为 false`() = runBlocking {
        step.migrate(context(legacyDetected = true))

        verifyBlocking(settingsManager) { setTtsMainEnabled(false) }
        verifyBlocking(settingsManager) { setTtsOverlayEnabled(false) }
    }

    @Test
    fun `未命中旧版残留时不动任何开关`() = runBlocking {
        step.migrate(context(legacyDetected = false))

        verifyBlocking(settingsManager, never()) { setTtsMainEnabled(false) }
        verifyBlocking(settingsManager, never()) { setTtsOverlayEnabled(false) }
    }
}
