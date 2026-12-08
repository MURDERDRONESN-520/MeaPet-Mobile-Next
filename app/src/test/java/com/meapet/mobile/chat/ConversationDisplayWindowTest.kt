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

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 显示锚点：它是"清除对话＝清屏"唯一的落点。
 *
 * 人已裁清屏不是清历史（清历史归多选删除），所以这里钉的是三件事——
 * 锚点只切显示、历史一条不少、上下文完全不受影响。
 * 三者各自独立是这次分层改造的全部内容，混掉任意两个就是原来那个 bug。
 */
class ConversationDisplayWindowTest {

    private fun msg(id: String) = ChatMessage(role = ChatRole.user, content = "c-$id", id = id)

    private fun managerWith(vararg ids: String): ConversationManager {
        val m = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        ids.forEach { m.addMessage(msg(it)) }
        return m
    }

    @Test
    fun noAnchorShowsEverything() {
        val m = managerWith("a", "b", "c")
        assertNull(m.displayAnchorId)
        assertEquals(listOf("a", "b", "c"), m.displayWindow().map { it.id })
    }

    /**
     * 清屏同时推**显示锚点**与**上下文游标**，但历史一条不动。
     *
     * 两把游标仍是两个独立机制（翻页只动显示、/compact 只动上下文），
     * 只是"清除对话"这个动作的语义就是结束当前会话：屏幕上清空、模型也不再带着旧账，
     * 而记录留着供人翻、供日记采、供 /memory 查——那正是"清屏不等于清历史"的意思。
     */
    @Test
    fun clearEndsTheSessionButKeepsTheRecord() {
        val m = managerWith("a", "b", "c")
        m.clear()

        assertEquals("c", m.displayAnchorId, "锚点推到最新一条")
        assertEquals(emptyList(), m.displayWindow(), "屏幕上立刻清空")
        assertEquals(emptyList(), m.contextWindow(), "当前会话结束：模型不再带着旧消息")
        assertEquals(3, m.size, "历史一条没少")

        m.addMessage(msg("d"))
        assertEquals(listOf("d"), m.displayWindow().map { it.id }, "清屏之后新说的照常出现")
        assertEquals(1, m.contextWindow().size, "新会话从零开始攒")
    }

    /** 锚点存 id 不存下标：删掉锚点前面的几条之后，显示起点不该因为下标平移而跳位。 */
    @Test
    fun anchorSurvivesDeletionBeforeIt() {
        val m = managerWith("a", "b", "c", "d")
        m.clear()                                   // 锚点 = "d"
        m.removeByIds(setOf("a"))                    // "d" 的下标从 3 变成 2

        assertEquals(emptyList(), m.displayWindow(), "锚点仍是 d：它之后没有消息")
        m.addMessage(msg("e"))
        assertEquals(listOf("e"), m.displayWindow().map { it.id })
    }

    /** 锚点指向的消息被删掉了 ⇒ 退回"整片都显示"，宁可多看几条，不要看不见正在说的。 */
    @Test
    fun missingAnchorFallsBackToShowingAll() {
        val m = managerWith("a", "b", "c")
        m.clear()                                   // 锚点 = "c"
        m.removeByIds(setOf("c"))                   // 锚点指向的那条没了

        assertEquals(listOf("a", "b"), m.displayWindow().map { it.id })
    }

    @Test
    fun anchorRoundTripsThroughTheEnvelope() {
        val m = managerWith("a", "b", "c")
        m.clear()
        val envelope = m.snapshotEnvelope()
        assertEquals("c", envelope.displayAfterId)

        val reopened = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        reopened.restore(envelope)
        assertEquals("c", reopened.displayAnchorId)
        assertTrue(reopened.displayWindow().isEmpty())
    }

    @Test
    fun clearSurvivesRestartWithoutLeakingOldMessageIntoFirstRequest() {
        // MP-S02（source-audit-fixes）：clear 把游标推到列表末尾（合法空上下文）；
        // 旧实现 restore 用 size-1 钳制，重启后首轮请求会把清除前最后一条带回去。
        val m = managerWith("a", "b", "c")
        m.clear()
        val envelope = m.snapshotEnvelope()
        assertEquals(3, envelope.contextStart, "清除后的空游标必须等于列表长度")

        val reopened = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        reopened.restore(envelope)
        assertEquals(3, reopened.contextStartPosition, "restore 不得把 size 钳成 size-1")
        val api = reopened.buildApiMessages(systemPrompt = "sys")
        assertTrue(api.none { it.content.contains("c-c") }, "首轮请求不得带清除前的最后一条")
        assertEquals(3, reopened.getMessages().size, "历史仍保留供人查看")
    }
}
