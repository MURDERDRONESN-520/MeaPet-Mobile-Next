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

package com.meapet.mobile.keepalive

/**
 * 在场复活档（self-initiative-system I7，人裁 2026-12-28 三档）。
 *
 * 背景：BOOT 到达时进程被动起来，现实现无条件 `acquire(INITIATIVE_CONSUMER)`，即「保护做成了复活」——
 * 上一次真退出（`/quit` / 主动关悬浮窗）的意愿不留痕迹，每次开机桌宠重新在场。本枚举把「BOOT 该不该复活」
 * 交用户定，判据只此一份。纯 JVM、零 Android 依赖，单测直接喂事实。
 *
 * 复活射程（人裁）：连同悬浮窗本体一起重开——BOOT 复活不仅立后台在场需求，还把悬浮窗服务重新开起来。
 *
 * 三档（人裁原话「3档，一是不复活，二是悬浮窗情况需要复活，三是任何情况都复活」）：
 * - [NONE]：BOOT 不复活（被动起来的进程不立在场需求）。
 * - [OVERLAY]（默认，真场景）：仅当「上次存在悬浮窗」才复活。这是裁决链④钉的正面场景——
 *   「如果上次存在悬浮窗，就需要在意外情况下复活」；其逆格是「上次存在悬浮窗、真退出后不复活」。
 * - [ALWAYS]：任何情况都复活（＝被本轮否决的现行为，作保留档供「就是要无差别在场」的人选）。
 *
 * 判据的来由（人裁 2026-12-29 推理链）：真问题「如何判定用户希望桌宠一直在场」不可解；
 * 「存在悬浮窗」是**假问题**，但它是用户表达该意愿的结果且有可观测抓手（悬浮窗本体），
 * 故「希望在场」≈「存在悬浮窗」。假问题可解、真问题不可解，且假问题可阻断真问题的发生
 * （另有 [ALWAYS] 恒复活出口）——「解决问题」与「解决真问题」脱钩：真问题未解，真目标达成。
 * 因此判据只钉「上次窗在」这一格，不设「用户点开 App 照常在场」之类逼近真问题的免检
 * （真机实测该免检等价于恒复活，已剪掉）。
 *
 * 真退出与意外的分界（人裁）：`/quit` 与主动关悬浮窗 = 真退出 → 落 [com.meapet.mobile.settings.SettingsKeys.OVERLAY_LAST_PRESENT] 为假；
 * 被系统杀（ROM/LMK）不算退出 → 旗标保持真，这正是 [OVERLAY] 要复活的「意外情况」。
 * 陷阱规避：[OVERLAY] 的复活判据是旗标本身（[shouldRevive] 收 [overlayWasPresent]），被系统杀不自动等于复活——
 * 没有悬浮窗时不复活，不滑进「无窗也复活」的 [ALWAYS]。
 */
enum class ReviveMode {
    NONE, OVERLAY, ALWAYS;

    /** BOOT 复活判据：[overlayWasPresent] = 上次 App 运行时悬浮窗是否在（[com.meapet.mobile.settings.SettingsKeys.OVERLAY_LAST_PRESENT]）。 */
    fun shouldRevive(overlayWasPresent: Boolean): Boolean = when (this) {
        ALWAYS -> true
        OVERLAY -> overlayWasPresent
        NONE -> false
    }

    /**
     * 复活时是否把悬浮窗本体重开（射程裁决「连窗重开」）。
     * 重开窗只在「上次窗在」时发生——即便 [ALWAYS] 也不凭空造一个从未存在过的窗（ALWAYS 无差别复活的是后台在场）。
     */
    fun shouldReopenOverlay(overlayWasPresent: Boolean): Boolean =
        shouldRevive(overlayWasPresent) && overlayWasPresent

    companion object {
        val DEFAULT = OVERLAY

        /** 宽容解析：大小写不敏感，未知值退化 [DEFAULT]——与 [com.meapet.mobile.config.MemoryMode.parse] 同口径。 */
        fun parse(raw: String?): ReviveMode = when (raw?.trim()?.lowercase()) {
            "none" -> NONE
            "overlay" -> OVERLAY
            "always" -> ALWAYS
            else -> DEFAULT
        }
    }
}
