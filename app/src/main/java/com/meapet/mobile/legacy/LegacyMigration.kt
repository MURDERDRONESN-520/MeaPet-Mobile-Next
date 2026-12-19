/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

import android.content.Context
import android.util.Log
import com.meapet.mobile.legacy.steps.LegacyDlcSwitchRename
import com.meapet.mobile.legacy.steps.LegacyTtsModelCleanup
import com.meapet.mobile.legacy.steps.LegacyTtsNativeLibCleanup
import com.meapet.mobile.legacy.steps.LegacyTtsSwitchReset
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.tts.model.TtsModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 版本迁移总入口（**长期基础设施**，不是一次性代码）。
 *
 * ## 定位
 * - **框架长期保留**：今后每次出现不兼容变更（模型包格式、存储结构、设置项语义等），都在这里新增一个 step
 * - **只有 `steps/` 下的具体迁移步骤是一次性代码**：每个 step 头部注明「预计移除版本 + 被引用点」，到期单独删除
 * - 唯一外部入口：`AppContainer.warmUp()`（App 启动时异步执行；业务代码不得直接引用本包）
 * - 新增迁移：实现 [LegacyMigrationStep] → 加入 [STEPS] → 补单测，不修改业务模块
 * - 模块纪律见同目录 `README.md`；当前 step 的引用点与移除计划见 `docs/legacy-compat.md`
 *
 * ## 行为
 * - 在 IO 线程按 [STEPS] 顺序执行，单步失败只记日志、不阻塞启动、不影响其它步骤
 * - 全部结束后调用 [TtsModelManager.refreshState] 同步 UI 状态
 */
internal object LegacyMigration {
    private const val TAG = "LegacyMigration"

    private val STEPS: List<LegacyMigrationStep> = listOf(
        LegacyTtsModelCleanup(),
        LegacyTtsNativeLibCleanup(),
        LegacyTtsSwitchReset(),
        LegacyDlcSwitchRename(),
    )

    suspend fun run(context: Context, settingsManager: SettingsManager, ttsModelManager: TtsModelManager) {
        withContext(Dispatchers.IO) {
            val ctx = LegacyMigrationContext(ttsModelManager.modelDir(), settingsManager)
            for (step in STEPS) {
                runCatching { step.migrate(ctx) }
                    .onFailure { Log.w(TAG, "旧版迁移步骤失败：${step.id}", it) }
            }
            ttsModelManager.refreshState()
            if (ctx.ttsLegacyDetected) Log.i(TAG, "旧版 TTS 残留已清理，两个语音开关已关闭，需重新下载模型")
        }
    }

    /**
     * "暴露更多选择"（统一转换总线用）：按 step id 执行单步。
     * @return true=找到并执行；false=无此 step（调用方按"不适用"处理）。
     * 步骤失败外抛（总线统一失败口径处置）；旧的 [run] 保持"失败只记日志不阻塞"语义。
     */
    suspend fun executeById(
        id: String,
        settingsManager: SettingsManager,
        ttsModelManager: TtsModelManager,
    ): Boolean = withContext(Dispatchers.IO) {
        val step = STEPS.firstOrNull { it.id == id } ?: return@withContext false
        val ctx = LegacyMigrationContext(ttsModelManager.modelDir(), settingsManager)
        step.migrate(ctx)
        ttsModelManager.refreshState()
        true
    }
}
