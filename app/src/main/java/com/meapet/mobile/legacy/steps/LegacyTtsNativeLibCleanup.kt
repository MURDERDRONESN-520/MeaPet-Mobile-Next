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
 * 旧版下载的 native 库残留清理（1.7.x → 1.8.0 升级路径）。
 *
 * **预计移除版本：1.9.0**
 * **被引用点：`LegacyMigration.STEPS`**
 *
 * 旧版曾把 `libonnxruntime.so` 下载到 `tts_model/lib/<abi>/`（约 20MB）；现 native 库随 sherpa AAR
 * 打包进 APK，不再需要下载，检测到 `lib/` 目录即整目录删除。当前已在 IO 线程，无需再包 CoroutineScope。
 */
internal class LegacyTtsNativeLibCleanup : LegacyMigrationStep {

    override val id: String = "tts-native-lib-cleanup"

    private companion object {
        private const val TAG = "LegacyTtsNativeLibCleanup"
    }

    override suspend fun migrate(context: LegacyMigrationContext) {
        val libDir = File(context.ttsModelDir, "lib")
        if (!libDir.exists()) return

        context.ttsLegacyDetected = true
        Log.i(TAG, "检测到旧版 native 库目录，清理残留")
        runCatching { libDir.deleteRecursively() }
            .onFailure { Log.w(TAG, "清理旧版 native 库目录失败", it) }
    }
}
