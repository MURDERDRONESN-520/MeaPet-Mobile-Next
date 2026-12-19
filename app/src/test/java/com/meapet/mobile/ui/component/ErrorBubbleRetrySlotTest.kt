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

package com.meapet.mobile.ui.component

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.meapet.mobile.R
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 错误卡片的重试位（error-passthrough A8，人裁 2026-12-18）。
 *
 * 起因：人 2026-12-19 裁「这个不好真机读，需要靠测试钉」。检索故障那张卡走的是
 * `ChatScreen.kt` 里 `onRetry = onRetry.takeIf { state.errorRetryTargetId != null }`
 * ——VM 侧不挂 target（钉在 ChatViewModelKnowledgeFaultCardTest），这一格钉它落到界面上是什么：
 * **只有右上角 dismiss，没有「重试」**。重试按钮只属于发送失败那一轮。
 *
 * 判据取文案与 contentDescription 的实际资源值（`composeRule.activity.getString`），
 * 不硬写中文——Robolectric 解析出的语言与 `stringResource` 同源，换语言也不会假红。
 * 形状先例：BlockedRegionScrollTest（Robolectric + Compose UI test，JVM 侧钉、不依赖真机）。
 */
@RunWith(AndroidJUnit4::class)
class ErrorBubbleRetrySlotTest {

    @get:Rule
    val composeRule = createComposeRule()

    // 判据取资源实际值，不硬写中文：与 stringResource 同一份资源，换语言不会假红
    private val appContext = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val retryText get() = appContext.getString(R.string.settings_retry)
    private val closeDesc get() = appContext.getString(R.string.common_close)

    /** 没有 onRetry：卡片照渲染，但整张卡上找不到「重试」这一格。 */
    @Test
    fun errorBubbleWithoutOnRetryHasNoRetryButton() {
        val message = "日记检索这次没成功：出网请求失败\n（原因：connection reset）"
        composeRule.setContent {
            ErrorBubble(
                message = message,
                onDismiss = {},
                onRetry = null,
            )
        }
        // 判语本身完整渲染（多行不截断）——它不在，"没有重试"就无从谈起
        composeRule.onNodeWithText(message).assertExists()
        composeRule.onNodeWithText(retryText).assertDoesNotExist()
    }

    /** 对照组：给了 onRetry 就必须有「重试」。缺了它，上一笔只是在测空气。 */
    @Test
    fun errorBubbleWithOnRetryRendersRetryButton() {
        var retried = false
        composeRule.setContent {
            ErrorBubble(
                message = "发送失败",
                onDismiss = {},
                onRetry = { retried = true },
            )
        }
        composeRule.onNodeWithText(retryText).performClick()
        composeRule.waitForIdle()
        assertTrue("给了 onRetry 就必须点得出重试", retried)
    }

    /** dismiss 是这张卡唯一给得出的出口：它在、且点得动。 */
    @Test
    fun errorBubbleDismissButtonWorks() {
        var dismissed = false
        composeRule.setContent {
            ErrorBubble(
                message = "日记检索这次没成功：出网请求失败",
                onDismiss = { dismissed = true },
                onRetry = null,
            )
        }
        composeRule.onNodeWithContentDescription(closeDesc).performClick()
        composeRule.waitForIdle()
        assertTrue("dismiss 必须点得动（这张卡只有这一个出口）", dismissed)
    }
}
