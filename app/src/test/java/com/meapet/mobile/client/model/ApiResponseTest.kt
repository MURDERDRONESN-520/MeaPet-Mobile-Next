/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 * Copyright (c) 2026 白喵喵喵喵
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

package com.meapet.mobile.client.model

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApiResponseTest {

    @Test
    fun modelIdsFromOpenAiDataArray() {
        val body = """
            {
              "object": "list",
              "data": [
                {"id": "gpt-4o", "object": "model"},
                {"id": "gpt-4o-mini", "object": "model"},
                {"id": "gpt-4o", "object": "model"}
              ]
            }
        """.trimIndent()
        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), ApiResponse.modelIds(body))
    }

    @Test
    fun modelIdsFromTopLevelArray() {
        val body = """[{"id":"claude-3"},{"id":"claude-3.5"}]"""
        assertEquals(listOf("claude-3", "claude-3.5"), ApiResponse.modelIds(body))
    }

    @Test
    fun modelIdsIgnoresBlankAndMissing() {
        val body = """{"data":[{"id":""},{"name":"no-id"},{"id":"  ok  "}]}"""
        assertEquals(listOf("ok"), ApiResponse.modelIds(body))
    }

    @Test
    fun modelIdsMalformedReturnsEmpty() {
        assertTrue(ApiResponse.modelIds("not-json").isEmpty())
        assertTrue(ApiResponse.modelIds("""{"data":null}""").isEmpty())
    }

    @Test
    fun chatCompletionContentExtractsMessage() {
        val body = """{"choices":[{"message":{"role":"assistant","content":"喵"}}]}"""
        assertEquals("喵", ApiResponse.chatCompletionContent(body))
    }

    // ── completion()：正文层的四档不塌缩（error-passthrough 解析层）──────
    // 旧 chatCompletionContent 把这四样全归 null，调用点只能在 null 上写一句笼统判词。

    @Test
    fun completionHasContent() {
        val p = ApiResponse.completion("""{"choices":[{"message":{"content":"喵"}}]}""")
        assertEquals(CompletionOutcome.HasContent, p.outcome)
        assertEquals("喵", p.content)
    }

    @Test
    fun completionReasoningOnlyIsDistinguishedFromEmpty() {
        val p = ApiResponse.completion(
            """{"choices":[{"message":{"content":"","reasoning_content":"想了很久"}}]}"""
        )
        assertEquals(CompletionOutcome.ReasoningOnly, p.outcome)
        assertNull(p.content)
    }

    @Test
    fun completionEmptyContent() {
        val p = ApiResponse.completion("""{"choices":[{"message":{"content":"   "}}]}""")
        assertEquals(CompletionOutcome.EmptyContent, p.outcome)
    }

    @Test
    fun completionNoChoicesForMalformedAndMissing() {
        assertEquals(CompletionOutcome.NoChoices, ApiResponse.completion("not-json").outcome)
        assertEquals(CompletionOutcome.NoChoices, ApiResponse.completion("""{"choices":[]}""").outcome)
    }

    @Test
    fun completionCarriesGatewayTextWhenPresent() {
        // 2xx 但网关塞了 error/message：原文比「没有内容」更该进判语
        val p = ApiResponse.completion(
            """{"choices":[{"message":{"content":""}}],"error":{"message":"context length exceeded"}}"""
        )
        assertEquals(CompletionOutcome.EmptyContent, p.outcome)
        assertEquals("context length exceeded", p.gatewayDetail)
    }

    // ── finish_reason 归一（DSH FinishReasonMap 口径，人 2026-12-18 裁「接」）──────
    // 它与 outcome 正交：HasContent + MAX_TOKENS = 半截正文，是真存在形状。

    @Test
    fun completionNormalizesOpenAiLengthToMaxTokens() {
        val p = ApiResponse.completion(
            """{"choices":[{"message":{"content":"写了一半","reasoning_content":"想了很久"},"finish_reason":"length"}]}"""
        )
        // 思考吃光输出预算后正文只有半截：outcome 仍是 HasContent，截断这一轴单独说
        assertEquals(CompletionOutcome.HasContent, p.outcome)
        assertEquals(CompletionFinishReason.MAX_TOKENS, p.finishReason)
    }

    @Test
    fun completionMaxTokensOnEmptyContentStillReportsTruncation() {
        val p = ApiResponse.completion(
            """{"choices":[{"message":{"content":"","reasoning_content":"只出了思考"},"finish_reason":"length"}]}"""
        )
        assertEquals(CompletionOutcome.ReasoningOnly, p.outcome)
        assertEquals(CompletionFinishReason.MAX_TOKENS, p.finishReason)
    }

    @Test
    fun completionStopAndUnknownFinishReason() {
        val stop = ApiResponse.completion(
            """{"choices":[{"message":{"content":"完整"},"finish_reason":"stop"}]}"""
        )
        assertEquals(CompletionFinishReason.STOP, stop.finishReason)
        // 字段缺席：网关不披露就不猜
        assertNull(ApiResponse.completion("""{"choices":[{"message":{"content":"完整"}}]}""").finishReason)
        // 未知值不硬报错、不猜档
        val odd = ApiResponse.completion(
            """{"choices":[{"message":{"content":"完整"},"finish_reason":"content_filter"}]}"""
        )
        assertNull(odd.finishReason)
    }

    @Test
    fun finishReasonNormalizedPerProtocol() {
        // Anthropic：顶层 stop_reason=max_tokens（非流式）
        assertEquals(
            CompletionFinishReason.MAX_TOKENS,
            ApiResponse.finishReasonFor(
                ProtocolKind.ANTHROPIC_MESSAGES,
                """{"content":[{"type":"text","text":"半截"}],"stop_reason":"max_tokens"}""",
            ),
        )
        // Google：candidate.finishReason 大写 MAX_TOKENS
        assertEquals(
            CompletionFinishReason.MAX_TOKENS,
            ApiResponse.finishReasonFor(
                ProtocolKind.GOOGLE_GENERATIVE_AI,
                """{"candidates":[{"content":{"parts":[{"text":"半截"}]},"finishReason":"MAX_TOKENS"}]}""",
            ),
        )
        // Responses：status=incomplete + incomplete_details.reason=max_output_tokens
        assertEquals(
            CompletionFinishReason.MAX_TOKENS,
            ApiResponse.finishReasonFor(
                ProtocolKind.OPENAI_RESPONSES,
                """{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[]}""",
            ),
        )
        // 各家正常收尾归 STOP
        assertEquals(
            CompletionFinishReason.STOP,
            ApiResponse.finishReasonFor(
                ProtocolKind.ANTHROPIC_MESSAGES,
                """{"content":[{"type":"text","text":"完整"}],"stop_reason":"end_turn"}""",
            ),
        )
    }

    @Test
    fun completionForNonCompletionsProtocolDoesNotFakeNoChoices() {
        // compact 摘要请求协议化后走这条：Anthropic 响应没有 choices，硬套 completion() 会把正常协议判成结构异常
        val p = ApiResponse.completionFor(
            ProtocolKind.ANTHROPIC_MESSAGES,
            """{"content":[{"type":"text","text":"摘要正文"}],"stop_reason":"end_turn"}""",
        )
        assertEquals(CompletionOutcome.HasContent, p.outcome)
        assertEquals("摘要正文", p.content)
        assertEquals(CompletionFinishReason.STOP, p.finishReason)
        val truncated = ApiResponse.completionFor(
            ProtocolKind.GOOGLE_GENERATIVE_AI,
            """{"candidates":[{"content":{"parts":[{"text":"半截摘要"}]},"finishReason":"MAX_TOKENS"}]}""",
        )
        assertEquals(CompletionOutcome.HasContent, truncated.outcome)
        assertEquals(CompletionFinishReason.MAX_TOKENS, truncated.finishReason)
    }

    @Test
    fun errorMessageFromNestedErrorObject() {
        val body = """{"error":{"message":"Rate limit exceeded for model gpt-4o","type":"rate_limit"}}"""
        assertEquals("Rate limit exceeded for model gpt-4o", ApiResponse.errorMessage(body))
    }

    @Test
    fun errorMessageFromPlainErrorString() {
        assertEquals("invalid key", ApiResponse.errorMessage("""{"error":"invalid key"}"""))
    }

    @Test
    fun errorMessageFromTopLevelMessage() {
        assertEquals("quota exhausted", ApiResponse.errorMessage("""{"message":"  quota exhausted  "}"""))
    }

    @Test
    fun errorMessageMalformedOrEmptyReturnsNull() {
        assertNull(ApiResponse.errorMessage("not-json"))
        assertNull(ApiResponse.errorMessage("""{"error":{"type":"rate_limit"}}"""))
        assertNull(ApiResponse.errorMessage("""{"error":"   "}"""))
        assertNull(ApiResponse.errorMessage("""[{"error":"array root"}]"""))
    }

    @Test
    fun promptTokens_readsStandardAndCompatFields() {
        // 上下文占用条的真实分子（人裁 2026-11-26）：标准字段 + 两种兼容别名。
        assertEquals(12345, ApiResponse.promptTokens("""{"usage":{"prompt_tokens":12345}}"""))
        assertEquals(678, ApiResponse.promptTokens("""{"usage":{"input_tokens":678}}"""))
        assertEquals(90, ApiResponse.promptTokens("""{"usage":{"promptTokens":90}}"""))
    }

    @Test
    fun promptTokens_missingOrMalformedReturnsNull() {
        assertNull(ApiResponse.promptTokens("not-json"))
        assertNull(ApiResponse.promptTokens("""{"choices":[]}"""))
        assertNull(ApiResponse.promptTokens("""{"usage":{"completion_tokens":5}}"""))
        assertNull(ApiResponse.promptTokens("""{"usage":{"prompt_tokens":"oops"}}"""))
        assertNull(ApiResponse.promptTokens("""{"usage":{"prompt_tokens":-1}}"""))
    }
}
