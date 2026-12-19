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

package com.meapet.mobile.legacy.steps

import com.meapet.mobile.legacy.LegacyMigrationContext
import com.meapet.mobile.legacy.LegacyMigrationStep

/**
 * DLC 装载轴退役：把三条改名开关的用户在用值从旧名搬进新名（dlc-as-plain-import 步 1）。
 *
 * **预计移除版本：迁移铺开后的第二个版本**
 * **被引用点：`LegacyMigration.STEPS`**
 *
 * 三条：`dlc_asr_enabled` → `asr_main_enabled`、`dlc_embedding_enabled` → `embedding_enabled`、
 * `dlc_translation_enabled` → `translation_enabled`。旧名是「这个 DLC 包装不装载」，
 * 新名是「这个功能用不用」——装载那一轴整轴退役（人裁 2026-12-13 / 2026-12-14）。
 *
 * 不搬会怎样：新名查无记录即落默认值，而「用户显式关过」与「从没拨过」在 DataStore 里同是缺席，
 * 只换名等于老用户升级后档位被静默改掉——这正是本次裁定要消除的「静默停掉已在用的功能」。
 * 搬值与幂等口径见 `SettingsManager.migrateDlcKeyNames()`。
 */
internal class LegacyDlcSwitchRename : LegacyMigrationStep {

    override val id: String = "dlc-switch-rename"

    override suspend fun migrate(context: LegacyMigrationContext) {
        context.settingsManager.migrateDlcKeyNames()
    }
}
