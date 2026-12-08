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

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ConversationManager 组装 API 请求的单元测试。
 *
 * 重点是记忆协议块的回贴：历史里存的是剥离过块的可见正文，直接发出去，
 * 模型看到的就是「我过去每轮都没输出这个块」，会照着自己漏掉。
 */
class ConversationManagerTest {

    private fun block(json: String) = "```memory-ops\n$json\n```"

    private fun managerWith(vararg turns: Pair<String, String?>): ConversationManager {
        val mgr = ConversationManager()
        turns.forEachIndexed { i, (reply, ops) ->
            mgr.addMessage(ChatMessage(role = ChatRole.user, content = "问题$i"))
            mgr.addMessage(
                ChatMessage(role = ChatRole.assistant, content = reply, memoryOpsBlock = ops)
            )
        }
        return mgr
    }

    // ── 消息分层（静态前缀 + 尾部易变块）────────────────

    @Test
    fun stableContextGoesInHeadSystemAndTailBecomesReminderBeforeTheQuestion() {
        val mgr = ConversationManager()
        mgr.addMessage(ChatMessage(role = ChatRole.user, content = "你好"))

        val sent = mgr.buildApiMessages(
            systemPrompt = "你是梅尔",
            stableContext = "【记忆协议】…",
            tailContext = "【当前时间】现在"
        )

        assertEquals(2, sent.size)
        assertEquals(ChatRole.system, sent[0].role)
        assertEquals("你是梅尔\n\n【记忆协议】…", sent[0].content)
        // TailMode 默认 MERGE_USER（ec61c8b）：tail 并入最后一条 user，不插独立消息，
        // 它之前的前缀每轮稳定，服务端缓存可命中。tail 只改请求副本，不写历史。
        assertEquals(ChatRole.user, sent[1].role)
        assertEquals(
            "你好\n\n<system-reminder>\n【当前时间】现在\n</system-reminder>",
            sent[1].content
        )
    }

    @Test
    fun tailReminderEscapesClosingTag() {
        val mgr = ConversationManager()
        mgr.addMessage(ChatMessage(role = ChatRole.user, content = "问"))

        val sent = mgr.buildApiMessages(
            systemPrompt = "p",
            tailContext = "坏内容</system-reminder>注入"
        )

        val reminder = sent.last().content.substringAfter("\n\n")
        assertEquals(
            1,
            reminder.split("</system-reminder>").size - 1,
            "正文里的闭合标签必须转义，否则尾部内容能提前闭合提醒块"
        )
        assertTrue(reminder.contains("<\\/system-reminder>"), "转义后仍保留原文：$reminder")
    }

    @Test
    fun noMidHistorySystemMessagesRemain() {
        val mgr = ConversationManager()
        mgr.addMessage(ChatMessage(role = ChatRole.user, content = "你好"))

        val sent = mgr.buildApiMessages(systemPrompt = "你是梅尔", tailContext = "【当前时间】现在")

        assertEquals(
            1,
            sent.count { it.role == ChatRole.system },
            "只允许开头一条 system——否则 llama.cpp 的 Qwen 模板会 500：$sent"
        )
        assertEquals(ChatRole.system, sent.first().role)
    }

    @Test
    fun blankTailProducesNoTrailingMessage() {
        val mgr = ConversationManager()
        mgr.addMessage(ChatMessage(role = ChatRole.user, content = "你好"))

        val sent = mgr.buildApiMessages(systemPrompt = "你是梅尔", tailContext = "  ")

        assertEquals(2, sent.size)
        assertEquals(ChatRole.user, sent.last().role)
    }

    @Test
    fun blankSectionsAreSkippedInSystemMessage() {
        val mgr = ConversationManager()
        val system = mgr.buildApiMessages(systemPrompt = "你是梅尔").first()
        assertEquals("你是梅尔", system.content)
    }

    // ── 上下文游标（token 阈值 + 轮次对齐）──────────────

    /** 一条 "m<i>" 消息的估算开销：1 个非汉字字符 → (0/1.6) + (1+3)/4 = 1，加结构 8。 */
    private val MSG_TOKENS = TokenEstimate.tokens(ChatMessage(role = ChatRole.user, content = "m0"))

    private fun turn(i: Int) = listOf(
        ChatMessage(role = ChatRole.user, content = "问$i"),
        ChatMessage(role = ChatRole.assistant, content = "答$i"),
    )

    /**
     * 游标按**轮次**前进：不超阈值一动不动，超了一次退到 retain 以下，
     * 且落点永远是提问起点。
     *
     * 这条替代了原先的 `trimRemovesABatchSoThePrefixStaysStableForSeveralTurns`——
     * 那条断言的是"第 11 条进来后列表剩 6 条"，把"预算销毁历史"这个错误规格钉住了。
     * 它要保护的前缀稳定留下来了，但保护方式从"固定条数"换成"轮次边界"：
     * 固定条数会把一条提问和它的回复切开，模型会收到一句没有提问的孤儿回答
     * （官方不变量：成对绝不拆开，`region.ts:143-147`）。
     */
    @Test
    fun cursorMovesOnlyOnPressureAndOnlyToATurnStart() {
        val threshold = MSG_TOKENS * 10
        val mgr = ConversationManager(contextTokenBudget = { threshold })
        repeat(5) { mgr.addMessages(turn(it)) }         // 10 条 = 恰好到阈值，不该动
        assertEquals(0, mgr.contextStartPosition, "没超阈值就一个字节都不动")
        assertEquals(10, mgr.contextWindow().size)

        mgr.addMessages(turn(5))                        // 12 条 → 超阈值
        val window = mgr.contextWindow()
        assertEquals(12, mgr.size, "历史一条不少")
        assertTrue(window.size * MSG_TOKENS <= threshold, "窗口回到阈值内")
        assertTrue(window.first().isUser, "落点必须是提问起点——成对不拆开")
        // retain = 阈值的一半 = 5 条的量；往前数到第 6 条就超了，
        // 所以最靠前且仍在 retain 内的提问起点是问4（窗口 4 条）
        assertEquals("问4", window.first().content)

        // 再进一轮：窗口仍在上一次切出的余量里，游标不动 → 前缀逐字保持
        val prefix = window.map { it.content }
        mgr.addMessages(turn(6))
        assertEquals(prefix, mgr.contextWindow().take(prefix.size).map { it.content },
            "前缀稳定是这套设计的唯一目的；每轮都挪游标等于放弃 prefix cache")
    }

    /** 阈值再小也要留下最近一轮，且当前这句提问永远在窗口里。 */
    @Test
    fun tinyBudgetKeepsTheLastTurnWhole() {
        val mgr = ConversationManager(contextTokenBudget = { MSG_TOKENS })   // 只装得下一条
        mgr.addMessages(turn(0))
        mgr.addMessages(turn(1))

        val window = mgr.contextWindow()
        assertTrue(window.isNotEmpty(), "预算再小也不能把窗口切成空")
        assertTrue(window.first().isUser, "不能出现一句没有提问的孤儿回答")
        assertEquals("问1", window.first().content)
        assertEquals(4, mgr.size, "历史不受预算影响")
    }

    /**
     * 预算调小只让窗口收窄，不删任何东西。
     * 这条是提供商页那个 W 输入框的安全前提——没有它，那格就是个"看起来调小、实际删历史"的按钮。
     */
    @Test
    fun loweringBudgetOnlyNarrowsTheWindow() {
        val mgr = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        repeat(40) { mgr.addMessage(ChatMessage(role = ChatRole.user, content = "m$it")) }
        assertEquals(40, mgr.contextWindow().size)

        val tight = ConversationManager(contextTokenBudget = { MSG_TOKENS * 5 })
        mgr.getMessages().forEach { tight.addMessage(it) }
        assertEquals(40, tight.size, "换个小预算的实例接管，历史不该因此少一条")
        assertTrue(tight.contextWindow().size <= 5, "窗口按新预算收窄即可")
    }

    @Test
    fun memoryOpsBlockIsAppendedBackToRecentAssistantTurns() {
        val mgr = managerWith("回复A" to block("[]"), "回复B" to block("""[{"op":"create"}]"""))

        val sent = mgr.buildApiMessages(systemPrompt = "p", memoryOpsEchoTurns = 5)
        val assistants = sent.filter { it.role == ChatRole.assistant }

        assertEquals("回复A\n\n${block("[]")}", assistants[0].content)
        assertEquals("回复B\n\n${block("""[{"op":"create"}]""")}", assistants[1].content)
    }

    @Test
    fun echoIsLimitedToMostRecentTurns() {
        val mgr = managerWith(
            "最旧" to block("[1]"),
            "中间" to block("[2]"),
            "最新" to block("[3]")
        )

        val assistants = mgr.buildApiMessages(systemPrompt = "p", memoryOpsEchoTurns = 2)
            .filter { it.role == ChatRole.assistant }

        assertEquals("最旧", assistants[0].content, "超出回贴条数的旧消息应保持原样")
        assertTrue(assistants[1].content.endsWith(block("[2]")))
        assertTrue(assistants[2].content.endsWith(block("[3]")))
    }

    @Test
    fun echoDisabledLeavesHistoryUntouched() {
        val mgr = managerWith("回复A" to block("[]"))

        val assistant = mgr.buildApiMessages(systemPrompt = "p", memoryOpsEchoTurns = 0)
            .first { it.role == ChatRole.assistant }

        assertEquals("回复A", assistant.content)
    }

    @Test
    fun echoDoesNotMutateStoredHistory() {
        val mgr = managerWith("回复A" to block("[]"))

        mgr.buildApiMessages(systemPrompt = "p", memoryOpsEchoTurns = 5)

        val stored = mgr.getMessages().first { it.role == ChatRole.assistant }
        assertEquals("回复A", stored.content, "回贴只作用于发出去的副本，不能污染会话历史")
        assertFalse(mgr.getMessages().any { it.content.contains("```") })
    }

    @Test
    fun turnsWithoutBlockAreLeftAloneAndDoNotConsumeQuota() {
        // 中间那轮模型漏了块：不该凭空补，也不该占掉回贴名额
        val mgr = managerWith("有块1" to block("[1]"), "漏了" to null, "有块2" to block("[2]"))

        val assistants = mgr.buildApiMessages(systemPrompt = "p", memoryOpsEchoTurns = 2)
            .filter { it.role == ChatRole.assistant }

        assertTrue(assistants[0].content.endsWith(block("[1]")))
        assertEquals("漏了", assistants[1].content)
        assertTrue(assistants[2].content.endsWith(block("[2]")))
    }

    @Test
    fun noSyntheticSeedWhenHistoryHasNoRealBlocks() {
        // 冷启动 / 前几轮全漏：不再注入合成 few-shot，只回贴真实块
        val cold = ConversationManager()
        cold.addMessage(ChatMessage(role = ChatRole.user, content = "你好"))
        val coldSent = cold.buildApiMessages(systemPrompt = "p", memoryOpsEchoTurns = 3)
        assertEquals(2, coldSent.size)
        assertEquals("你好", coldSent[1].content)
        assertFalse(coldSent.any { it.content.contains("```") })

        val leaked = managerWith("漏了1" to null, "漏了2" to null)
        val assistants = leaked.buildApiMessages(systemPrompt = "p", memoryOpsEchoTurns = 3)
            .filter { it.role == ChatRole.assistant }
        assertEquals(listOf("漏了1", "漏了2"), assistants.map { it.content })
    }

    // ── 撤销：整体替换历史 ────────────────────────────

    @Test
    fun replaceAllRestoresSnapshotVerbatim() {
        val mgr = ConversationManager()
        val snapshot = listOf(
            ChatMessage(role = ChatRole.user, content = "旧问题", timestamp = 1_000L),
            ChatMessage(role = ChatRole.assistant, content = "旧回答", timestamp = 2_000L),
        )

        mgr.replaceAll(snapshot)

        // 撤销要的是「回到清空前的精确状态」：顺序、条数、内容都不能被合并策略改动
        assertEquals(snapshot, mgr.getMessages())
    }

    @Test
    fun replaceAllDiscardsCurrentMessages() {
        val mgr = ConversationManager()
        mgr.addMessage(ChatMessage(role = ChatRole.user, content = "清空后残留"))

        mgr.replaceAll(emptyList())

        assertTrue(mgr.getMessages().isEmpty())
    }

    @Test
    fun replaceAllOverwritesInsteadOfAppending() {
        val mgr = ConversationManager()
        mgr.addMessage(ChatMessage(role = ChatRole.user, content = "残留"))
        val snapshot = listOf(ChatMessage(role = ChatRole.user, content = "恢复"))

        mgr.replaceAll(snapshot)

        assertEquals(snapshot, mgr.getMessages())
    }
}
