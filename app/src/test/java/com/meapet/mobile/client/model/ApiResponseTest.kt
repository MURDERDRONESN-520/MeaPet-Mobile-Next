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
