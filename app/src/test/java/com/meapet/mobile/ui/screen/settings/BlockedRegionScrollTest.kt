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

package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 灰区的交互契约（blocked-when-scroll-blackhole）。
 *
 * 起因：人 2026-11-06 裁「总开关关着时下面各项变灰且不可点」；真机 2026-12-17 报
 * 「图像通道展开后无法下拉」。旧实现把「不可点」做成「容器在 Initial 通道吞掉整棵子树的每一颗
 * 事件」，被吞掉的不只是点击——祖先 `verticalScroll` 的 touchSlop 阶段一看到自己的 change 被消费
 * 就取消手势（1.10.4 字节码：`awaitTouchSlopOrCancellation` 的 `437: invokevirtual isConsumed`
 * → `443: aconst_null`），于是灰区成了滚动黑洞。
 *
 * 钉两头：**落在灰区上的拖动仍要把页面滚走**（BUG 不复发），**灰区里的开关仍点不动**
 * （裁定不破、界面照渲染）。另附一条旧形状复现——没有它，第一条只是在测空气。
 */
@RunWith(AndroidJUnit4::class)
class BlockedRegionScrollTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** 旧 `blockedWhen` 的复制（生产代码已删），只用来证明这套测试抓得住那个黑洞。 */
    private fun Modifier.legacySwallow(blocked: Boolean): Modifier =
        if (!blocked) this
        else this.pointerInput(blocked) {
            awaitEachGesture {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                }
            }
        }

    /** 灰区在视口顶部、下面垫 900dp 尾巴：手指落在灰区里，页面又确实还有得滚。 */
    @Composable
    private fun ScrollableWithRegion(
        scroll: ScrollState,
        region: @Composable () -> Unit,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .testTag(TAG_ROOT)
        ) {
            region()
            Box(Modifier.fillMaxWidth().height(900.dp))
        }
    }

    @Composable
    private fun blockedSwitchRow() {
        SettingsSwitchRow(
            label = "灰区开关",
            checked = false,
            darkTheme = false,
            onCheckedChange = {},
            modifier = Modifier.testTag(TAG_BLOCKED_SWITCH),
        )
    }

    @Test
    fun dragOnBlockedRegionStillScrollsThePage() {
        val scroll = ScrollState(0)
        composeRule.setContent {
            ScrollableWithRegion(scroll) {
                BlockedRegion(blocked = true) { blockedSwitchRow() }
            }
        }
        val before = scroll.value
        composeRule.onNodeWithTag(TAG_BLOCKED_SWITCH).performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertTrue(
            "落在灰区上的拖动必须把页面滚走；实测 scroll.value 保持 $before 就说明 MOVE 又被吞了",
            scroll.value > before,
        )
    }

    /** 旧形状必须复现黑洞，否则本项的根因结论没有实测依据。 */
    @Test
    fun legacyEventSwallowIsWhatMadeTheRegionUnscrollable() {
        val scroll = ScrollState(0)
        composeRule.setContent {
            ScrollableWithRegion(scroll) {
                Column(Modifier.fillMaxWidth().legacySwallow(true)) { blockedSwitchRow() }
            }
        }
        val before = scroll.value
        composeRule.onNodeWithTag(TAG_BLOCKED_SWITCH).performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        assertTrue(
            "旧形状必须复现「灰区上滚不动」；实测 scroll.value 从 $before 变成 ${scroll.value}",
            scroll.value == before,
        )
    }

    /** 要素②+③：灰区里那一格照渲染，但点不动——由控件自身 disabled 承担。 */
    @Test
    fun switchInsideBlockedRegionIsDisabledButStillRendered() {
        composeRule.setContent {
            BlockedRegion(blocked = true) { SettingsSwitchRow(
                label = "灰区开关",
                checked = false,
                darkTheme = false,
                onCheckedChange = {},
            ) }
        }
        composeRule.onNodeWithText("灰区开关").assertExists()
        composeRule.onNode(isToggleable()).assertIsNotEnabled()
    }

    @Test
    fun switchOutsideBlockedRegionStaysTogglable() {
        var toggled = false
        composeRule.setContent {
            BlockedRegion(blocked = false) { SettingsSwitchRow(
                label = "非灰区开关",
                checked = false,
                darkTheme = false,
                onCheckedChange = { toggled = true },
            ) }
        }
        composeRule.onNode(isToggleable()).assertIsEnabled()
        composeRule.onNode(isToggleable()).performClick()
        composeRule.waitForIdle()
        assertTrue("不灰的地方必须照旧拨得动", toggled)
    }

    /** 嵌套灰区：外层灰着时内层不得「翻身」变可点（旧写法层层套的语义要保持）。 */
    @Test
    fun nestedBlockedRegionStaysBlocked() {
        composeRule.setContent {
            BlockedRegion(blocked = false) {
                BlockedRegion(blocked = true) { SettingsSwitchRow(
                    label = "内层开关",
                    checked = false,
                    darkTheme = false,
                    onCheckedChange = {},
                ) }
            }
        }
        composeRule.onNode(isToggleable()).assertIsNotEnabled()
    }

    /** 「缺模型」这类自身前置条件与灰区是两个理由，但都要落到「拨不动」。 */
    @Test
    fun ownPrerequisiteStillDisablesSwitchOutsideBlockedRegion() {
        composeRule.setContent {
            BlockedRegion(blocked = false) { SettingsSwitchRow(
                label = "缺模型的开关",
                checked = false,
                darkTheme = false,
                onCheckedChange = {},
                enabled = false,
            ) }
        }
        composeRule.onNode(isToggleable()).assertIsNotEnabled()
    }

    private companion object {
        const val TAG_ROOT = "blocked-region-root"
        const val TAG_BLOCKED_SWITCH = "blocked-region-switch"
    }
}
