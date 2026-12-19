/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.meapet.mobile.live2d.moc3

/**
 * 清除闸：目标网格数超过 [MAX_HIDE] 就拒绝清除。
 *
 * 口径出处 = `moc3tool.py` 的 `--max-hide`（默认 **8**，见 moc3tool.py:17、:974）：
 * 批量修补时 `len(tg) > max_hide` 直接**跳过不修**（moc3tool.py:481-483）。
 * 人裁 2026-12-13「在转换上应完全以原脚本为准」⇒ App 侧原先的
 * `needsConfirm`（>200 个或 >20% 才二次确认，Moc3ToolController 旧 :100-101）**作废**：
 * 那是把脚本的一档硬拒换成了"通常不用确认就改用户资产"，宽松一个数量级。
 *
 * 立场（脚本的理由）：判定目标多到几十个的模型，通常不是注入件——
 * 大面积"可疑"往往是判据撞上了正常元素，此时清除的误伤风险高于收益。
 */
internal object Moc3FixGate {

    /** 与脚本 `--max-hide` 默认值一致：超过就拒。 */
    const val MAX_HIDE = 8

    sealed class Decision {
        /** 允许清除。 */
        data class Allowed(val targets: Int) : Decision()

        /** 拒绝清除：目标超过 [MAX_HIDE]。 */
        data class Refused(val targets: Int) : Decision()
    }

    fun decide(targets: Int): Decision =
        if (targets > MAX_HIDE) Decision.Refused(targets) else Decision.Allowed(targets)
}
