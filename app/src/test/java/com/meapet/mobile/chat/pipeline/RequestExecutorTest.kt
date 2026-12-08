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

package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.model.ProtocolKind
import com.meapet.mobile.client.test.FakeHttpClientEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** RequestExecutor 独立验收：Fake 引擎注入 401/402/5xx/正常/网络异常/取消。 */
class RequestExecutorTest {

    // 模拟真实文案解析器（测试桩）：按资源 id 返回含关键信息的文案
    private fun text(res: Int, args: Array<out Any?>) = when (res) {
        com.meapet.mobile.R.string.api_error_timeout -> "请求超时"
        com.meapet.mobile.R.string.api_error_network -> "网络连接失败"
        com.meapet.mobile.R.string.api_error_detail_fmt -> "${args.getOrNull(0)}（服务端返回：${args.getOrNull(1)}）"
        com.meapet.mobile.R.string.api_error_exception_fmt -> "${args.getOrNull(0)}（原因：${args.getOrNull(1)}）"
        else -> "HTTP错误$res"
    }
    private fun executor(handler: suspend (com.meapet.mobile.client.HttpRequest) -> HttpResponse): DefaultRequestExecutor {
        val engine = FakeHttpClientEngine(handler)
        return DefaultRequestExecutor(
            assembler = DefaultRequestAssembler(),
            transport = DefaultRequestTransport(engine),
            classifier = DefaultResponseClassifier(::text),
            observer = DefaultRequestObserver(),
        )
    }

    private suspend fun run(ex: RequestExecutor) = ex.execute(
        protocol = ProtocolKind.OPENAI_COMPLETIONS,
        model = "m", provider = "p", apiKey = "k", baseUrl = "https://api.example.com/v1",
        messages = emptyList(), temperature = null, maxTokens = null, tools = JsonArray(emptyList()),
        effort = "", compat = null, turnId = "t1",
    )

    @Test
    fun `正常响应返回单帧Success`() = runTest {
        val ex = executor { HttpResponse(200, """{"choices":[{"message":{"content":"OK"}}]}""".encodeToByteArray(), null) }
        val outcome = run(ex)
        assertTrue(outcome is RequestOutcome.Success)
        val frame = (outcome as RequestOutcome.Success).frames.first()
        assertTrue(frame.rawBody!!.contains("OK"))
        assertTrue(frame.isFinal)
    }

    @Test
    fun `401映射HTTP4XX与文案`() = runTest {
        val ex = executor { HttpResponse(401, """{"error":{"message":"bad key"}}""".encodeToByteArray(), null) }
        val outcome = run(ex) as RequestOutcome.Failure
        assertEquals(FailureKind.HTTP_4XX, outcome.kind)
        assertEquals(401, outcome.statusCode)
        assertEquals("bad key", outcome.detail)
        // 文案解析器由调用方注入，此处断言"拼进了网关 detail"这一职责
        assertTrue("实际message=${outcome.message}", outcome.message.contains("bad key"))
    }

    @Test
    fun `402映射HTTP4XX`() = runTest {
        val ex = executor { HttpResponse(402, "{}".encodeToByteArray(), null) }
        val outcome = run(ex) as RequestOutcome.Failure
        assertEquals(FailureKind.HTTP_4XX, outcome.kind)
    }

    @Test
    fun `5xx映射HTTP5XX`() = runTest {
        val ex = executor { HttpResponse(500, "{}".encodeToByteArray(), null) }
        assertEquals(FailureKind.HTTP_5XX, (run(ex) as RequestOutcome.Failure).kind)
    }

    @Test
    fun `网络异常映射分类而非raw透传`() = runTest {
        val ex = executor { throw java.net.SocketTimeoutException("timeout") }
        val outcome = run(ex) as RequestOutcome.Failure
        assertEquals(FailureKind.NETWORK_TIMEOUT, outcome.kind)
        assertTrue(outcome.message.contains("超时"))
    }

    @Test
    fun `UNKNOWN网络异常把原因拼进文案而非吞成HTTP0`() = runTest {
        val ex = executor { throw java.net.UnknownHostException("api.example.com") }
        val outcome = run(ex) as RequestOutcome.Failure
        assertEquals(FailureKind.UNKNOWN, outcome.kind)
        assertTrue("实际message=${outcome.message}", outcome.message.contains("api.example.com"))
        assertTrue("实际message=${outcome.message}", outcome.message.contains("原因"))
        assertEquals("api.example.com", outcome.detail)
    }

    @Test
    fun `UNKNOWN空异常message退回generic不拼空串`() = runTest {
        val failure = DefaultResponseClassifier(::text)
            .classifyNetwork(java.io.IOException())
        assertEquals(FailureKind.UNKNOWN, failure.kind)
        assertEquals("HTTP错误${com.meapet.mobile.R.string.api_error_generic}", failure.message)
    }

    @Test
    fun `TIMEOUT与CONNECT不拼原因维持固定文案`() = runTest {
        val c = DefaultResponseClassifier(::text)
        val timeout = c.classifyNetwork(java.net.SocketTimeoutException("Read timed out after 30s"))
        assertEquals(FailureKind.NETWORK_TIMEOUT, timeout.kind)
        assertEquals("请求超时", timeout.message) // 不拼异常串：归类已明确，固定文案够用
        val connect = c.classifyNetwork(java.net.ConnectException("Connection refused"))
        assertEquals(FailureKind.NETWORK_CONNECT, connect.kind)
        assertEquals("网络连接失败", connect.message)
    }

    @Test
    fun `observer记录attempt与耗时`() = runTest {
        val recorded = mutableListOf<Pair<String, RequestOutcome>>()
        val engine = FakeHttpClientEngine { HttpResponse(200, "{}".encodeToByteArray(), null) }
        val ex = DefaultRequestExecutor(
            DefaultRequestAssembler(), DefaultRequestTransport(engine),
            DefaultResponseClassifier(::text),
            DefaultRequestObserver { turn, outcome, _ -> recorded += turn to outcome },
        )
        run(ex)
        assertEquals(1, recorded.size)
        assertEquals("t1", recorded[0].first)
        assertTrue(recorded[0].second is RequestOutcome.Success)
    }
}
