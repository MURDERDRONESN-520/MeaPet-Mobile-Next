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
import java.io.File

/**
 * 旧版 4 模块 ONNX 模型清理（1.7.x → 1.8.0 升级路径）。
 *
 * **预计移除版本：1.9.0**
 * **被引用点：`LegacyMigration.STEPS`**
 *
 * 旧版模型 `enc_p/dp/flow/dec.onnx`（约 73MB）与新 sherpa 6 文件包不兼容，检测到任一即**整目录删除**
 * `tts_model/`（破坏性设计：混合目录一并删除，由用户重新下载或本地 zip 导入）。
 */
internal class LegacyTtsModelCleanup : LegacyMigrationStep {

    override val id: String = "tts-model-cleanup"

    private companion object {
        private const val TAG = "LegacyTtsModelCleanup"

        /** 旧版 4 模块模型文件名。 */
        private val LEGACY_MODEL_FILES = listOf("enc_p.onnx", "dp.onnx", "flow.onnx", "dec.onnx")
    }

    override suspend fun migrate(context: LegacyMigrationContext) {
        val legacyFound = LEGACY_MODEL_FILES.any { File(context.ttsModelDir, it).exists() }
        if (!legacyFound) return

        context.ttsLegacyDetected = true
        Log.i(TAG, "检测到旧版 4 模块模型，清理后需重新下载 sherpa 模型包")
        runCatching { context.ttsModelDir.deleteRecursively() }
            .onFailure { Log.w(TAG, "清理旧版模型失败", it) }
    }
}
