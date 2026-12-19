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

package com.meapet.mobile.knowledge

import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.client.model.CompletionOutcome
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端回退路的失败形状（error-passthrough A8，人裁 2026-12-18）：
 * 断线/契约耗尽 = 带因抛出，不塌成与"翻完真无条目"同形的空列表。
 * 档位缺席（没配 client）与真无命中仍返回空、不抛——判据是「本该有却没有的」。
 */
class CloudSweepPathFailureTest {

    private fun unit(id: String) = EventUnit(id = id, date = "2026-11-11", content = "正文")

    private fun path(engine: FakeHttpClientEngine) = CloudSweepPath(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test",
                baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" },
                engine = engine,
            )
        },
        modelProvider = { "gpt-test" },
    )

    /** 断线不是"翻不出来"：立即放弃、不烧剩下的重试，带 NETWORK 因上报（此前只留一句 Log.w）。 */
    @Test
    fun networkFailureThrowsOnceWithNetworkFault() = runTest {
        var attempts = 0
        val engine = FakeHttpClientEngine {
            attempts++
            error("connection reset")
        }
        val failure = assertThrows(SemanticSearchFailure::class.java) {
            runBlocking { path(engine).score("海边那次", listOf(unit("a"))) }
        }
        assertEquals(SemanticSearchFault.Kind.NETWORK, failure.fault.kind)
        assertTrue(failure.fault.detail.orEmpty().contains("connection reset"))
        assertTrue("断线不烧剩余重试：只发一次: attempts=$attempts", attempts == 1)
    }

    /** 契约重试耗尽带末次的解析类别与网关原文（与日志同一份信息，不再只进日志）。 */
    @Test
    fun contractRetriesExhaustedThrowsWithOutcomeAndGatewayDetail() = runTest {
        val engine = FakeHttpClientEngine {
            HttpResponse(
                statusCode = 200,
                body = """{"choices":[{"message":{"role":"assistant","content":"","reasoning_content":"想了很久"},"finish_reason":"stop"}]}"""
                    .encodeToByteArray(),
                contentType = "application/json",
            )
        }
        val failure = assertThrows(SemanticSearchFailure::class.java) {
            runBlocking { path(engine).score("海边那次", listOf(unit("a"))) }
        }
        assertEquals(SemanticSearchFault.Kind.CONTRACT, failure.fault.kind)
        // 空正文但带 reasoning_content → ReasoningOnly；网关无 error.message → detail 缺席是事实，不编
        assertEquals(CompletionOutcome.ReasoningOnly, failure.fault.outcome)
        assertTrue("契约类重试耗尽才上报（MAX_ATTEMPTS=3）: ${engine.requests.size}", engine.requests.size == 3)
    }

    /** 中途坏一次、末次成功：不报故障——只有耗尽才上报，重试语义不变。 */
    @Test
    fun retryThenSuccessDoesNotReportFault() = runTest {
        var attempt = 0
        val engine = FakeHttpClientEngine {
            attempt++
            if (attempt == 1) {
                HttpResponse(200, """{"oops":1}""".encodeToByteArray(), "application/json")
            } else {
                HttpResponse(
                    200,
                    """{"choices":[{"message":{"role":"assistant","content":"{\"picks\":[{\"id\":\"a\",\"score\":0.9}]}"}}]}"""
                        .encodeToByteArray(),
                    "application/json",
                )
            }
        }
        val out = runBlocking { path(engine).score("海边那次", listOf(unit("a"))) }
        assertEquals(listOf("a"), out.map { it.eventId })
    }

    /** 翻完了但真没有相关条目 = 设计内降级，返回空、不抛。 */
    @Test
    fun emptyPicksAreNotAFault() = runTest {
        val engine = FakeHttpClientEngine {
            HttpResponse(
                200,
                """{"choices":[{"message":{"role":"assistant","content":"{\"picks\":[]}"}}]}"""
                    .encodeToByteArray(),
                "application/json",
            )
        }
        assertTrue(runBlocking { path(engine).score("无关问题", listOf(unit("a"))) }.isEmpty())
    }

    /** 档位缺席（没配 client）不是故障：available=false，连请求都不发。 */
    @Test
    fun missingClientIsTierNotFault() = runTest {
        val noClient = CloudSweepPath(clientProvider = { null }, modelProvider = { "m" })
        assertTrue(!noClient.available)
        assertTrue(runBlocking { noClient.score("问题", listOf(unit("a"))) }.isEmpty())
    }

}
