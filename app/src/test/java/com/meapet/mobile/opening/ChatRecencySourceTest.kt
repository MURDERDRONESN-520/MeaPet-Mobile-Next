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

package com.meapet.mobile.opening

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 近因素材源三重窗的纯 JVM 契约钉（self-initiative M2，I2 已裁「最近 3–5 轮 ∧ ≤30min ∧
 * 未跨事件边界，越界降级不删除」）。每腿各钉一格；降级 ≠ 删除钉的是「本类不删历史」。
 */
class ChatRecencySourceTest {

    private val date = LocalDate.parse("2026-12-27")
    private val zone = ZoneOffset.UTC

    private fun mgrWith(vararg msgs: ChatMessage) = ConversationManager().also { it.addMessages(msgs.toList()) }

    private fun msg(role: ChatRole, content: String, at: Long, block: (ChatMessage) -> ChatMessage = { it }) =
        block(ChatMessage(role = role, content = content, timestamp = at))

    @Test
    fun `窗内聊天产出一条近因片段`() = runTest {
        val now = 1_000_000L
        val mgr = mgrWith(
            msg(ChatRole.user, "今天好冷", at = now - 20_000),
            msg(ChatRole.assistant, "是啊，多穿点", at = now - 10_000),
        )
        val source = ChatRecencySource(conversationManager = mgr, nowMs = { now })
        val snippets = source.contribute(date, zone)
        assertEquals(1, snippets.size)
        assertEquals("刚才的聊天", snippets.first().label)
        assertTrue(snippets.first().text.contains("用户：今天好冷"))
        assertTrue(snippets.first().text.contains("桌宠：是啊，多穿点"))
    }

    @Test
    fun `轮数窗 - 只取最近 maxMessages 条`() = runTest {
        val now = 1_000_000L
        val mgr = ConversationManager()
        repeat(10) { i -> mgr.addMessage(msg(ChatRole.user, "第${i}轮", at = now - (10 - i) * 1000)) }
        val source = ChatRecencySource(conversationManager = mgr, maxMessages = 6, nowMs = { now })
        val text = source.contribute(date, zone).first().text
        assertTrue(text.contains("第9轮"))
        assertTrue(text.contains("第4轮")) // 6 条 = 第4..9
        assertTrue(!text.contains("第3轮"))
    }

    @Test
    fun `时间窗 - 最后一轮超 30min 不采（降级不删除）`() = runTest {
        val now = 1_000_000L
        val mgr = mgrWith(msg(ChatRole.user, "很久以前聊的", at = now - 31L * 60_000))
        val source = ChatRecencySource(conversationManager = mgr, nowMs = { now })
        assertEquals(emptyList<OpeningSnippet>(), source.contribute(date, zone))
        // 降级 ≠ 删除：历史本身还在（本类不写任何状态）
        assertEquals(1, mgr.getMessages().size)
    }

    @Test
    fun `事件边界 - 最后一轮早于上次 AppLaunch 不采`() = runTest {
        val now = 1_000_000L
        // 聊完（t=0）→ 用户换场 AppLaunch（t=5s）→ 本拍 t=10s：那段不再是「刚才」。
        val mgr = mgrWith(msg(ChatRole.user, "换场前聊的", at = now - 10_000))
        val source = ChatRecencySource(
            conversationManager = mgr,
            lastBoundaryMs = { now - 5_000 },
            nowMs = { now },
        )
        assertEquals(emptyList<OpeningSnippet>(), source.contribute(date, zone))
    }

    @Test
    fun `事件边界后新聊的照采`() = runTest {
        val now = 1_000_000L
        // AppLaunch（t=-5s）之后聊的：没跨边界，采。
        val mgr = mgrWith(msg(ChatRole.user, "换场后聊的", at = now - 4_000))
        val source = ChatRecencySource(
            conversationManager = mgr,
            lastBoundaryMs = { now - 5_000 },
            nowMs = { now },
        )
        assertEquals(1, source.contribute(date, zone).size)
    }

    @Test
    fun `injected summary failed streaming 都不算聊过的话`() = runTest {
        val now = 1_000_000L
        val mgr = mgrWith(
            msg(ChatRole.user, "识屏塞入", at = now - 8_000) { it.copy(injected = true) },
            msg(ChatRole.assistant, "compact 摘要", at = now - 7_000) { it.copy(summary = true) },
            msg(ChatRole.user, "没送达的", at = now - 6_000) { it.copy(failed = true) },
            msg(ChatRole.assistant, "还在流式", at = now - 5_000) { it.copy(isStreaming = true) },
            msg(ChatRole.user, "真正的聊天", at = now - 4_000),
        )
        val source = ChatRecencySource(conversationManager = mgr, nowMs = { now })
        val snippets = source.contribute(date, zone)
        assertEquals(1, snippets.size)
        assertTrue(snippets.first().text.contains("真正的聊天"))
        assertTrue(!snippets.first().text.contains("识屏塞入"))
        assertTrue(!snippets.first().text.contains("compact 摘要"))
        assertTrue(!snippets.first().text.contains("没送达的"))
        assertTrue(!snippets.first().text.contains("还在流式"))
    }

    @Test
    fun `单条截断 perMessageChars`() = runTest {
        val now = 1_000_000L
        val long = "长".repeat(500)
        val mgr = mgrWith(msg(ChatRole.user, long, at = now - 1_000))
        val source = ChatRecencySource(conversationManager = mgr, perMessageChars = 200, nowMs = { now })
        val text = source.contribute(date, zone).first().text
        // 「用户：」前缀 3 字 + 200 字正文
        assertEquals(203, text.length)
    }

    @Test
    fun `空历史返回空表`() = runTest {
        val source = ChatRecencySource(conversationManager = ConversationManager(), nowMs = { 1_000_000 })
        assertEquals(emptyList<OpeningSnippet>(), source.contribute(date, zone))
    }
}
