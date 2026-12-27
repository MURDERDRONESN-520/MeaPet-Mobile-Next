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

package com.meapet.mobile.ack

/**
 * 注册制知情闸（unified-ack-gates，人裁 2026-12-02「这都需要注册」「统一页统一的目的是
 * 首开一次性展示，避免反复打扰用户」）。
 *
 * 一条闸 = 一个出端功能的两个布尔：
 * - [enabled]：功能启用真值（各自 DataStore 键，功能侧运行时判定读它，注册制不代管）；
 * - [notified]：这条告知是否已处理过。处理只发生在统一知情页那一次（选「开启」或「不开启」都算处理）。
 *
 * 出现口径：统一页只在「启动可见 && 已启用 && 没告知过」时出现该闸；出现即处理、处理即出列，
 * **永不再问**——旧「暂不→下次打开再问」的反复打扰轴已废除（旧 KnowledgeAckDialog 的「暂不」形态作废）。
 * 默认关闭的功能（取诗两线）首开不出现；设置页拨开关不弹窗、只落 enabled，告知在下次启动的统一页。
 *
 * 闸的真值源仍是各自的 DataStore 键（acked 语义即 notified，旧键零数据迁移）。
 */
class AckGate(
    val id: String,
    val titleRes: Int,
    val bodyRes: Int,
    /** 正文格式参（取诗/检索线带端点 URL、备份带键数）——与旧独立弹窗的 stringResource 参同口径。 */
    val bodyArgs: List<Any> = emptyList(),
    /** 两颗按钮文案：「不开启」/「开启」。做出选择即 notified，功能落 enabled。 */
    val disableRes: Int,
    val enableRes: Int,
    /**
     * 是否在启动统一页出现。备份「包里有什么」这类**动作侧告知**恒 false——
     * 它的正文含「口令是你唯一的密钥、没有找回途径」，必须落在导出当场才起作用。
     */
    val startupVisible: Boolean = true,
    /** 功能启用真值：读各自 DataStore 键的内存快照（启动链上快照已 awaitLoaded）。 */
    val enabled: () -> Boolean,
    /** 告知已处理过：读各自 DataStore 键（旧 xxx_acked 键即此语义）。 */
    val notified: () -> Boolean,
    private val onDecision: suspend (accepted: Boolean) -> Unit,
) {
    /** accepted=「开启」（enabled=true）或「不开启」（enabled=false）；两种都写 notified。 */
    suspend fun decide(accepted: Boolean) = onDecision(accepted)

    companion object {
        const val DIARY = "diary-gen"
        const val POETRY = "poetry"
        const val POETRY_SEARCH = "poetry-search"
        const val BACKUP = "backup"
        const val UPDATE_CHECK = "update-check"
        const val DAILY_OPENING = "daily-opening"
        const val TALK_NOW = "talk-now"
    }
}
