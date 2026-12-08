/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 MuXue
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

package com.meapet.mobile.chat

import com.meapet.mobile.chat.tools.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

/**
 * 启动时清掉孤立 tool 消息（tool-call-history-pairing）。
 *
 * 旧历史 assistant 没存 tool_calls，只有 tool 消息落库 → 重建请求 400。存量 arguments
 * 不可复原，人裁彻底清掉孤立 tool。钉：清孤立、同 callId 不同 turnId 不误删、
 * 清理后持久化（避免每轮重扫）。
 */
class OrphanToolMessageCleanupTest {

    /** 捕获 persistAsync 的 fake store（只实现清理路径用到的接口）。 */
    private class CapturingStore : ConversationStore {
        var lastPersisted: ConversationEnvelope? = null
        override suspend fun loadEnvelope(): ConversationEnvelope = ConversationEnvelope()
        override fun persistAsync(snapshot: ConversationEnvelope) { lastPersisted = snapshot }
        override suspend fun persist(snapshot: ConversationEnvelope) { lastPersisted = snapshot }
        override fun archivedMonths(): List<YearMonth> = emptyList()
        override suspend fun loadArchived(month: YearMonth): ConversationEnvelope? = null
        override suspend fun loadArchivedPool(): List<ChatMessage> = emptyList()
        override suspend fun messagesBetween(fromInclusive: Long, toExclusive: Long): List<ChatMessage> = emptyList()
        override suspend fun removeFromShards(ids: Set<String>): Int = 0
        override suspend fun clearArchivedShards(): Int = 0
        override suspend fun editInShard(id: String, content: String): Boolean = false
        override fun parseSnapshot(text: String): List<ChatMessage>? = null
        override suspend fun exportText(): String? = null
        override fun hasCipherStoredData(): Boolean = false
    }

    private fun assistant(turnId: String, vararg calls: ToolCall) = ChatMessage(
        role = ChatRole.assistant, content = "我先查一下", turnId = turnId, toolCalls = calls.toList(),
    )
    private fun tool(turnId: String, callId: String) = ChatMessage(
        role = ChatRole.tool, content = "结果", turnId = turnId, toolCallId = callId,
    )

    @Test
    fun `restore清掉孤立tool并持久化`() {
        val store = CapturingStore()
        val cm = ConversationManager(store = store)
        // 旧历史：只有 tool，没有 assistant 声明（assistant 的 toolCalls 字段缺席）
        val orphan = tool("t1", "call-1")
        cm.restore(ConversationEnvelope(messages = listOf(orphan)))

        assertFalse("孤立 tool 必须被清掉", cm.getMessages().any { it.role == ChatRole.tool })
        assertTrue("清理结果必须落盘", store.lastPersisted != null)
        assertFalse(store.lastPersisted!!.messages.any { it.role == ChatRole.tool })
    }

    @Test
    fun `配对的assistant与tool都保留`() {
        val store = CapturingStore()
        val cm = ConversationManager(store = store)
        val call = ToolCall("call-1", "web_search", "{}")
        cm.restore(ConversationEnvelope(messages = listOf(assistant("t1", call), tool("t1", "call-1"))))

        val history = cm.getMessages()
        assertEquals(2, history.size)
        assertTrue(history.any { it.role == ChatRole.assistant })
        assertTrue(history.any { it.role == ChatRole.tool })
    }

    @Test
    fun `同callId不同turnId不误删`() {
        val store = CapturingStore()
        val cm = ConversationManager(store = store)
        // t1 声明并消费 call-1；t2 的 tool 也带 call-1 但无声明 → 是孤儿，应删
        val call = ToolCall("call-1", "web_search", "{}")
        cm.restore(ConversationEnvelope(messages = listOf(
            assistant("t1", call), tool("t1", "call-1"), tool("t2", "call-1"),
        )))

        val history = cm.getMessages()
        assertEquals(2, history.size)
        assertTrue("t1 的合法 tool 保留", history.any { it.role == ChatRole.tool && it.turnId == "t1" })
        assertFalse("t2 的孤儿 tool 被删", history.any { it.role == ChatRole.tool && it.turnId == "t2" })
    }

    @Test
    fun `同一callId重复结果只认首条后一条当孤儿`() {
        val store = CapturingStore()
        val cm = ConversationManager(store = store)
        val call = ToolCall("call-1", "web_search", "{}")
        cm.restore(ConversationEnvelope(messages = listOf(
            assistant("t1", call), tool("t1", "call-1"), tool("t1", "call-1"),
        )))

        assertEquals(2, cm.getMessages().size)
    }

    @Test
    fun `restore清孤儿后游标同步平移不吞掉新入史的提问`() {
        // 真机 bug（source-audit-fixes）：clear 后 contextStart=9，restore 时 prune 删 1 条孤儿
        // 变 8 条但游标仍 9 → 发新消息后 contextWindow 跳过 user，请求只剩 tail 提醒。
        val store = CapturingStore()
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE }, store = store)
        val messages = listOf(
            ChatMessage(role = ChatRole.user, content = "旧提问", turnId = "t1"),
            tool("t1", "orphan-call"),  // 孤儿：无 assistant 声明
        )
        cm.restore(ConversationEnvelope(messages = messages, contextStart = 2, displayAfterId = "x"))
        assertEquals(1, cm.getMessages().size)
        assertEquals("删 1 条后游标必须从 2 平移到 1", 1, cm.contextStartPosition)

        cm.addMessage(ChatMessage(role = ChatRole.user, content = "重启后第一句", turnId = "t2"))
        val api = cm.buildApiMessages(systemPrompt = "sys")
        assertTrue(
            "新入史的提问必须出现在请求里: ${api.map { it.content }}",
            api.any { it.content == "重启后第一句" },
        )
    }

    @Test
    fun `没有孤儿时不触发持久化`() {
        val store = CapturingStore()
        val cm = ConversationManager(store = store)
        cm.restore(ConversationEnvelope(messages = listOf(
            ChatMessage(role = ChatRole.user, content = "你好", turnId = "t1"),
        )))

        assertEquals(null, store.lastPersisted)
    }
}
