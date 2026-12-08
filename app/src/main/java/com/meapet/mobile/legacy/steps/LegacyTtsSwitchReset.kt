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

package com.meapet.mobile.legacy.steps

import android.util.Log
import com.meapet.mobile.legacy.LegacyMigrationContext
import com.meapet.mobile.legacy.LegacyMigrationStep

/**
 * 旧版 TTS 残留命中后关闭两个语音开关（1.7.x → 1.8.0 升级路径）。
 *
 * **预计移除版本：1.9.0**
 * **被引用点：`LegacyMigration.STEPS`**（必须排在模型 / native 库清理之后，依赖前两步置位
 * [LegacyMigrationContext.ttsLegacyDetected]）
 *
 * 旧模型已被删除、需要重新下载，若沿用旧开关值会出现「开关开着但模型未就绪」的误导状态，
 * 因此主界面与悬浮窗两个开关一起置 false，由用户重新准备模型后手动开启。
 */
internal class LegacyTtsSwitchReset : LegacyMigrationStep {

    override val id: String = "tts-switch-reset"

    private companion object {
        private const val TAG = "LegacyTtsSwitchReset"
    }

    override suspend fun migrate(context: LegacyMigrationContext) {
        if (!context.ttsLegacyDetected) return

        context.settingsManager.setTtsMainEnabled(false)
        context.settingsManager.setTtsOverlayEnabled(false)
        Log.i(TAG, "旧版 TTS 残留已清理，主界面与悬浮窗语音开关已关闭")
    }
}
