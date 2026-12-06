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
    fun `没有孤儿时不触发持久化`() {
        val store = CapturingStore()
        val cm = ConversationManager(store = store)
        cm.restore(ConversationEnvelope(messages = listOf(
            ChatMessage(role = ChatRole.user, content = "你好", turnId = "t1"),
        )))

        assertEquals(null, store.lastPersisted)
    }
}
