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

import com.meapet.mobile.settings.SettingsKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 复活档纯逻辑单测（self-initiative-system I7，人裁 2026-12-28 三档）。
 *
 * 钉四格：
 * 1. 三档真值表（[ReviveMode.shouldRevive] 对「上次窗在」两值的完整组合）；
 * 2. 陷阱格——档 OVERLAY 在「窗不在」时绝不复活（裁决点名：被系统杀不自动等于复活，
 *    不能滑进「哪怕没有悬浮窗也复活」的纯复活）；
 * 3. 射程格——连窗重开只在「复活且窗在」时成立，档 ALWAYS 也不凭空造从未存在过的窗；
 * 4. 解析宽容性与出厂默认（与 [SettingsKeys.Defaults.OVERLAY_REVIVE_MODE] 同源）。
 */
class ReviveModeTest {

    @Test
    fun `三档真值表 窗在与不在两值都钉住`() {
        // 档 NONE：任何情况都不复活（窗在也不复活——用户明确「不复活」就是字面意思）。
        assertFalse(ReviveMode.NONE.shouldRevive(overlayWasPresent = true))
        assertFalse(ReviveMode.NONE.shouldRevive(overlayWasPresent = false))

        // 档 OVERLAY（真场景）：窗在才复活。
        assertTrue(ReviveMode.OVERLAY.shouldRevive(overlayWasPresent = true))
        assertFalse(ReviveMode.OVERLAY.shouldRevive(overlayWasPresent = false))

        // 档 ALWAYS：任何情况都复活（＝被本轮否决的现行为，作保留档）。
        assertTrue(ReviveMode.ALWAYS.shouldRevive(overlayWasPresent = true))
        assertTrue(ReviveMode.ALWAYS.shouldRevive(overlayWasPresent = false))
    }

    @Test
    fun `陷阱格 被系统杀不自动等于复活 无窗时档 OVERLAY 不复活`() {
        // 裁决原文：档 OVERLAY 的语境是「如果上次存在悬浮窗，就需要在意外情况下复活」。
        // 「被系统杀」提供的是「意外」那一格，不提供「窗在」那一格——判据只有旗标本身。
        // 旗标假（出厂没开过窗 / 真退出后）时复活必须为假，否则档 OVERLAY 退化成 ALWAYS。
        assertFalse(ReviveMode.OVERLAY.shouldRevive(overlayWasPresent = false))
        // 出厂默认旗标 = 假：第一次 BOOT 不复活（SettingsKeys.Defaults 那一格与此对齐）。
        assertFalse(SettingsKeys.Defaults.OVERLAY_LAST_PRESENT)
        assertFalse(ReviveMode.DEFAULT.shouldRevive(SettingsKeys.Defaults.OVERLAY_LAST_PRESENT))
    }

    @Test
    fun `射程格 连窗重开只在复活且窗在时成立`() {
        // 人裁射程：BOOT 复活时连同悬浮窗本体一起重开。
        assertTrue(ReviveMode.OVERLAY.shouldReopenOverlay(overlayWasPresent = true))
        // 不复活就不重开窗（NONE 即便旗标真也不开窗——撤除在场意愿的语义包含不留窗）。
        assertFalse(ReviveMode.NONE.shouldReopenOverlay(overlayWasPresent = true))
        assertFalse(ReviveMode.OVERLAY.shouldReopenOverlay(overlayWasPresent = false))
        // ALWAYS 复活的是「后台在场」，不是窗：旗标假时不凭空造一个从未存在过的窗。
        assertTrue(ReviveMode.ALWAYS.shouldRevive(overlayWasPresent = false))
        assertFalse(ReviveMode.ALWAYS.shouldReopenOverlay(overlayWasPresent = false))
        assertTrue(ReviveMode.ALWAYS.shouldReopenOverlay(overlayWasPresent = true))
    }

    @Test
    fun `parse 宽容 大小写空白未知值退化默认`() {
        assertEquals(ReviveMode.NONE, ReviveMode.parse("none"))
        assertEquals(ReviveMode.NONE, ReviveMode.parse("NONE"))
        assertEquals(ReviveMode.OVERLAY, ReviveMode.parse(" Overlay "))
        assertEquals(ReviveMode.ALWAYS, ReviveMode.parse("always"))
        // 未知/空/缺失一律退化默认档，不抛、不猜第四档。
        assertEquals(ReviveMode.DEFAULT, ReviveMode.parse(null))
        assertEquals(ReviveMode.DEFAULT, ReviveMode.parse(""))
        assertEquals(ReviveMode.DEFAULT, ReviveMode.parse("sometimes"))
    }

    @Test
    fun `出厂默认与设置键默认同源`() {
        // 设置里存的字符串（SettingsKeys.Defaults.OVERLAY_REVIVE_MODE）必须解析成代码里的默认档，
        // 任一边改了而另一边不同步，这条就红。
        assertEquals(ReviveMode.DEFAULT, ReviveMode.parse(SettingsKeys.Defaults.OVERLAY_REVIVE_MODE))
        assertEquals(ReviveMode.OVERLAY, ReviveMode.DEFAULT)
        // 存的是枚举名小写（SettingsManager.setOverlayReviveMode 的落法）。
        assertEquals("overlay", ReviveMode.OVERLAY.name.lowercase())
        assertEquals(3, ReviveMode.entries.size)
    }
}
