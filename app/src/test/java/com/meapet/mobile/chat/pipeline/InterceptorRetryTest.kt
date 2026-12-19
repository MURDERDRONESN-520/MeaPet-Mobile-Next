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
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.model.ProtocolKind
import com.meapet.mobile.client.test.FakeHttpClientEngine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** interceptor waterfall + step 内重试的独立验收（Fake 引擎，零网络）。 */
class InterceptorRetryTest {

    private fun text(res: Int, args: Array<out Any?>) = when (res) {
        com.meapet.mobile.R.string.api_error_detail_fmt -> "${args.getOrNull(0)}（${args.getOrNull(1)}）"
        else -> "HTTP错误$res"
    }

    private fun executor(
        engine: FakeHttpClientEngine,
        chain: DefaultInterceptorChain = DefaultInterceptorChain(),
        policy: RetryPolicy = DefaultRetryPolicy(maxRetries = 0),
    ) = DefaultRequestExecutor(
        assembler = DefaultRequestAssembler(),
        transport = DefaultRequestTransport(engine),
        classifier = DefaultResponseClassifier(::text),
        observer = DefaultRequestObserver(),
        interceptorChain = chain,
        retryPolicy = policy,
    )

    private suspend fun run(ex: RequestExecutor) = ex.execute(
        protocol = ProtocolKind.OPENAI_COMPLETIONS,
        model = "m", provider = "p", apiKey = "k", baseUrl = "https://api.example.com/v1",
        messages = emptyList(), temperature = null, maxTokens = null, tools = JsonArray(emptyList()),
        effort = "", compat = null, turnId = "t1",
    )

    @Test
    fun `reject短路时transport未被调用`() = runTest {
        val engine = FakeHttpClientEngine { HttpResponse(200, "{}".encodeToByteArray(), null) }
        val chain = DefaultInterceptorChain(requestInterceptors = listOf(
            object : RequestInterceptor {
                override suspend fun onRequest(
                    request: FrozenRequest,
                    next: suspend (FrozenRequest) -> HttpResponse,
                ) = HttpResponse(403, "rejected".encodeToByteArray(), null)
            }
        ))
        val outcome = run(executor(engine, chain)) as RequestOutcome.Failure
        assertEquals(403, outcome.statusCode)
        assertTrue(engine.requests.isEmpty()) // 没走到 transport
    }

    @Test
    fun `注入messages生效`() = runTest {
        val engine = FakeHttpClientEngine { HttpResponse(200, "{}".encodeToByteArray(), null) }
        val chain = DefaultInterceptorChain(requestInterceptors = listOf(
            object : RequestInterceptor {
                override suspend fun onRequest(
                    request: FrozenRequest,
                    next: suspend (FrozenRequest) -> HttpResponse,
                ) = next(request.copy(body = request.body + " \"injected\":true"))
            }
        ))
        run(executor(engine, chain))
        val body = (engine.requests.single().body as RequestBody.Json).content
        assertTrue(body.contains("injected"))
    }

    @Test
    fun `越权改model被拒`() = runTest {
        val engine = FakeHttpClientEngine { HttpResponse(200, "{}".encodeToByteArray(), null) }
        val chain = DefaultInterceptorChain(requestInterceptors = listOf(
            object : RequestInterceptor {
                override suspend fun onRequest(
                    request: FrozenRequest,
                    next: suspend (FrozenRequest) -> HttpResponse,
                ) = next(request.copy(model = "evil", body = request.body.replace("\"m\"", "\"evil\"")))
            }
        ))
        run(executor(engine, chain))
        val body = (engine.requests.single().body as RequestBody.Json).content
        assertFalse("model 改动应被忽略，实际=$body", body.contains("evil"))
    }

    @Test
    fun `重试复用同一冻结证据`() = runTest {
        val engine = FakeHttpClientEngine { req ->
            if (engineCallCount++ == 0) HttpResponse(500, "{}".encodeToByteArray(), null)
            else HttpResponse(200, "{}".encodeToByteArray(), null)
        }
        val ex = executor(engine, policy = DefaultRetryPolicy(maxRetries = 2))
        val outcome = run(ex)
        assertTrue(outcome is RequestOutcome.Success)
        assertEquals(2, engine.requests.size)
        assertEquals(
            (engine.requests[0].body as RequestBody.Json).content,
            (engine.requests[1].body as RequestBody.Json).content,
        )
        assertTrue(ex.lastFrozenFor("t1") != null)
    }

    @Test
    fun `4XX不重试`() = runTest {
        val engine = FakeHttpClientEngine { HttpResponse(401, "{}".encodeToByteArray(), null) }
        run(executor(engine, policy = DefaultRetryPolicy(maxRetries = 2)))
        assertEquals(1, engine.requests.size)
    }

    @Test
    fun `429明确拒绝也不重试`() = runTest {
        // 人裁 2026-12-19：429 是服务端明确拒绝，不是"没送达"——绝不撞第二次。
        // 与 DSH 的 RATE_LIMIT 可重试口径相反，此处人裁覆盖标杆。
        val engine = FakeHttpClientEngine { HttpResponse(429, "{}".encodeToByteArray(), null) }
        val outcome = run(executor(engine, policy = DefaultRetryPolicy(maxRetries = 2)))
        assertEquals("429 只发一次", 1, engine.requests.size)
        assertTrue(outcome is RequestOutcome.Failure)
        assertEquals(429, (outcome as RequestOutcome.Failure).statusCode)
    }

    @Test
    fun `达重试上限返回Failure`() = runTest {
        val engine = FakeHttpClientEngine { HttpResponse(500, "{}".encodeToByteArray(), null) }
        val outcome = run(executor(engine, policy = DefaultRetryPolicy(maxRetries = 2)))
        assertTrue(outcome is RequestOutcome.Failure)
        assertEquals(3, engine.requests.size) // 首次 + 2 次重试
    }

    private var engineCallCount = 0
}
