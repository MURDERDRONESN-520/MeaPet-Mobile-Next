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

package com.meapet.mobile.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** 上下文分段统计：屏上横条的数字与实际裁剪同源（TokenEstimate），这段一旦分错就会误导用户。 */
class ContextUsageTest {

    @Test
    fun `四段各自统计且 total 等于四段之和`() {
        val messages = listOf(
            ChatMessage(role = ChatRole.system, content = "系统提示词"),
            ChatMessage(role = ChatRole.user, content = "你好"),
            ChatMessage(role = ChatRole.assistant, content = "你好喵"),
            ChatMessage(role = ChatRole.tool, content = "工具结果", toolCallId = "c1", toolName = "web_search"),
        )
        val tail = "时间：今天\n相关记忆"
        val usage = ContextUsage.from(
            apiMessages = messages,
            tailTokens = TokenEstimate.tokens(tail),
            window = 32_768,
            threshold = 20_000,
        )

        assertEquals(TokenEstimate.tokens(messages[0].content), usage.system)
        assertEquals(TokenEstimate.tokens(messages[3]), usage.tools)
        assertEquals(TokenEstimate.tokens(tail), usage.injection)
        // messages 段 = 其余（user+assistant）扣除 tailTokens——即便这条测试里 tail 没真并进
        // user，from() 也照样扣，防止调用方传了 tail 又让它被算进对话段（双算）。
        val restTokens = TokenEstimate.tokens(messages[1]) + TokenEstimate.tokens(messages[2])
        assertEquals((restTokens - TokenEstimate.tokens(tail)).coerceAtLeast(0), usage.messages)
        assertEquals(usage.system + usage.messages + usage.tools + usage.injection, usage.total)
        assertEquals(32_768, usage.window)
        assertEquals(20_000, usage.threshold)
    }

    @Test
    fun `ratio 按模型窗口算而非压缩阈值`() {
        val usage = ContextUsage(system = 100, messages = 300, tools = 50, injection = 50, window = 1000, threshold = 800)
        assertEquals(500, usage.total)
        assertEquals(0.5f, usage.ratio, 0.0001f)
        val zero = ContextUsage(window = 0)
        assertEquals(0f, zero.ratio, 0.0001f)
    }

    @Test
    fun `tail 并入 user 后从对话段扣除_不双算`() {
        // 真实请求里 tail 被并入最后一条 user（TailMode.MERGE_USER），apiMessages 的 user 含 tail。
        // 这里模拟：user 正文 = 原文 + tail，调用方另外传入 tailTokens，from() 必须把 tail 扣掉。
        val tail = "每轮都变的注入文本"
        val tailTokens = TokenEstimate.tokens(tail)
        val userWithTail = "问题" + tail
        val messages = listOf(
            ChatMessage(role = ChatRole.system, content = "sys"),
            ChatMessage(role = ChatRole.user, content = userWithTail),
        )
        val usage = ContextUsage.from(messages, tailTokens, 4096, 2048)
        val expected = (TokenEstimate.tokens(messages[1]) - tailTokens).coerceAtLeast(0)
        assertEquals(expected, usage.messages)
        assertEquals(tailTokens, usage.injection)
    }

    @Test
    fun `真实usage在场时分段缩放后求和等于真实总量`() {
        // 人裁 2026-11-26：总量用 API 真实 prompt_tokens，分段本地估算只决定占比。
        val usage = ContextUsage(
            system = 100, messages = 300, tools = 50, injection = 50,
            window = 32768, threshold = 20000, actual = 1000,
        )
        assertEquals(1000, usage.total)
        assertTrue("实测标识", usage.isActual)
        assertEquals("四段缩放后严格求和=真实总量", 1000, usage.scaled.sum())
        assertEquals(4, usage.scaled.size)
    }

    @Test
    fun `无真实usage时回落本地估算且分段原样`() {
        val usage = ContextUsage(system = 100, messages = 300, tools = 50, injection = 50, window = 32768)
        assertEquals(500, usage.total)
        assertFalse("估算标识", usage.isActual)
        assertEquals(listOf(100, 300, 50, 50), usage.scaled)
    }
}
