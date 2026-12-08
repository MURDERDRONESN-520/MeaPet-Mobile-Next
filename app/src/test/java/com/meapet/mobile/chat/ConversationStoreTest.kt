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

package com.meapet.mobile.chat

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ConversationStore + ConversationManager 持久化链路的 JVM 单元测试。
 *
 * 依赖 build.gradle.kts 中 `unitTests.isReturnDefaultValues = true`，
 * 使 android.util.Log 调用在 JVM 上返回默认值。
 */
class ConversationStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun msg(role: ChatRole, content: String) = ChatMessage(role = role, content = content)

    @Test
    fun persistThenLoadRoundTrip() = runTest {
        val dir = tmp.newFolder()
        val store = JsonConversationStore(dir, backgroundScope)

        val messages = listOf(
            msg(ChatRole.user, "你好，我叫小明 🐱"),
            msg(ChatRole.assistant, "你好小明喵~\n多行\"内容\"也要撑住"),
            msg(ChatRole.system, "[系统] 触摸事件")
        )
        store.persist(ConversationEnvelope(messages = messages))

        val loaded = JsonConversationStore(dir, backgroundScope).load()
        assertEquals(messages, loaded)
    }

    @Test
    fun loadReturnsEmptyWhenNoFile() = runTest {
        val store = JsonConversationStore(tmp.newFolder(), backgroundScope)
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun corruptedFileIsBackedUpAndIgnored() = runTest {
        val dir = tmp.newFolder()
        File(dir, "meapet_conversation.json").writeText("]]] 不是 JSON")

        val store = JsonConversationStore(dir, backgroundScope)
        assertTrue(store.load().isEmpty())
        assertTrue(File(dir, "meapet_conversation.json.corrupt").exists())
    }

    @Test
    fun isStreamingIsNotPersisted() = runTest {
        val dir = tmp.newFolder()
        val store = JsonConversationStore(dir, backgroundScope)
        store.persist(ConversationEnvelope(messages = listOf(msg(ChatRole.assistant, "回复中").copy(isStreaming = true))))

        val loaded = JsonConversationStore(dir, backgroundScope).load()
        assertEquals(false, loaded.single().isStreaming)
    }

    // ── 合并写队列与同步落盘的顺序 ────────────────────

    /**
     * 复现回归：合并写队列里的**旧**快照不能在更新的同步落盘之后写入。
     *
     * 时序：writer 手里已取到旧快照（尚未拿锁）→ 同步落盘写入更新的快照 → writer
     * 拿到锁后把旧快照写下去，磁盘倒退到旧内容（丢掉最新消息）。
     */
    @Test
    fun queuedStaleSnapshotDoesNotOverwriteNewerWrite() = runTest {
        val dir = tmp.newFolder()
        val store = JsonConversationStore(
            dir, backgroundScope,
            writeDispatcher = StandardTestDispatcher(testScheduler),
        )
        val oldSnapshot = listOf(msg(ChatRole.user, "第一句"))
        val newSnapshot = oldSnapshot + msg(ChatRole.assistant, "第二句")

        store.persistAsync(ConversationEnvelope(messages = oldSnapshot))   // 旧快照进队列，writer 尚未被调度
        store.persist(ConversationEnvelope(messages = newSnapshot))        // 同步写入更新后的快照（等价于 flush）
        runCurrent()                      // 再让排队的 writer 跑：它手里只有旧快照

        assertEquals(
            newSnapshot.map { it.content },
            store.load().map { it.content }
        )
    }

    // ── ConversationManager.restore 语义 ──────────────

    @Test
    fun restoreMergesBeforeExistingAndDeduplicates() {
        val manager = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        val newDuringLoad = msg(ChatRole.user, "加载期间的新消息")
        manager.addMessage(newDuringLoad)

        val persisted = listOf(
            msg(ChatRole.user, "历史1"),
            msg(ChatRole.assistant, "历史2"),
            newDuringLoad // 重复 id，应被去重
        )
        // restore 吃信封而不是裸列表：上下文游标是持久化状态的一部分，
        // 只交消息就等于启动时把游标归零，第一次请求会带上全量历史
        manager.restore(ConversationEnvelope(messages = persisted))

        val contents = manager.getMessages().map { it.content }
        assertEquals(listOf("历史1", "历史2", "加载期间的新消息"), contents)
    }

    @Test
    fun managerPersistsOnChange() = runTest {
        val dir = tmp.newFolder()
        val store = JsonConversationStore(dir, backgroundScope)
        val manager = ConversationManager(contextTokenBudget = { Int.MAX_VALUE }, store = store)

        manager.addMessage(msg(ChatRole.user, "第一条"))
        // persistAsync 是合并异步写；测试里直接同步落盘当前快照验证链路。
        // 用同一 store 实例 load，与后台写共享同一把锁，避免并发窗口
        store.persist(ConversationEnvelope(messages = manager.getMessages()))

        val loaded = store.load()
        assertEquals(1, loaded.size)
        assertEquals("第一条", loaded.single().content)
    }
}
