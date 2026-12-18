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

/** 大模块独立验收：RequestExecutor / ResultHandler 组装后行为。 */
class BigModulesTest {

    private fun text(res: Int, args: Array<out Any?>) = when (res) {
        com.meapet.mobile.R.string.api_error_detail_fmt -> "${args.getOrNull(0)}（${args.getOrNull(1)}）"
        else -> "错误$res"
    }

    private fun makeExecutor(engine: FakeHttpClientEngine) = DefaultRequestExecutor(
        DefaultRequestAssembler(),
        DefaultRequestTransport(engine),
        DefaultResponseClassifier(::text),
        DefaultRequestObserver(),
    )

    private suspend fun exec(ex: RequestExecutor) = ex.execute(
        protocol = ProtocolKind.OPENAI_COMPLETIONS,
        model = "m", provider = "p", apiKey = "k", baseUrl = "https://api.example.com/v1",
        messages = emptyList(), temperature = null, maxTokens = null, tools = JsonArray(emptyList()),
        effort = "", compat = null, turnId = "t1",
    )

    @Test
    fun `大模块端到端-正常请求到HandledResult`() = runTest {
        val engine = FakeHttpClientEngine {
            HttpResponse(200, """{"choices":[{"message":{"content":"你好"}}]}""".encodeToByteArray(), null)
        }
        val executor = makeExecutor(engine)
        val outcome = exec(executor)
        assertTrue(outcome is RequestOutcome.Success)
        val handler = DefaultResultHandler(
            DefaultResponseParser(), DefaultReasoningValidator(),
            DefaultResultProjector({ _, _ -> }, { _, _ -> }), DefaultErrorPresenter(),
            text = { res, args -> "«R$res»:${args.joinToString()}" },
        )
        val result = handler.handle(outcome, ProtocolKind.OPENAI_COMPLETIONS, "", "t1")
        assertTrue(result is HandledResult.Assistant)
        assertEquals("你好", (result as HandledResult.Assistant).content)
    }

    @Test
    fun `冻结证据复用-重试不重新装配`() = runTest {
        val engine = FakeHttpClientEngine {
            HttpResponse(200, """{"choices":[{"message":{"content":"OK"}}]}""".encodeToByteArray(), null)
        }
        val ex = makeExecutor(engine)
        exec(ex) // 首次 assemble
        val frozen = ex.lastFrozenFor("t1")
        assertTrue("应有冻结证据", frozen != null)
        // 用 reuse 重试：再次执行（engine 应收到 2 次，frozen 内容一致）
        ex.execute(
            protocol = ProtocolKind.OPENAI_COMPLETIONS, model = "m", provider = "p",
            apiKey = "k", baseUrl = "https://api.example.com/v1", messages = emptyList(),
            temperature = null, maxTokens = null, tools = null, effort = "", compat = null,
            turnId = "t1", reuse = frozen,
        )
        assertEquals(2, engine.requests.size)
        assertEquals(frozen!!.body, (engine.requests[1].body as com.meapet.mobile.client.RequestBody.Json).content)
    }

    @Test
    fun `大模块端到端-401到Error`() = runTest {
        val engine = FakeHttpClientEngine {
            HttpResponse(401, """{"error":{"message":"bad"}}""".encodeToByteArray(), null)
        }
        val outcome = exec(makeExecutor(engine)) as RequestOutcome.Failure
        val result = DefaultResultHandler(
            DefaultResponseParser(), DefaultReasoningValidator(),
            DefaultResultProjector({ _, _ -> }, { _, _ -> }), DefaultErrorPresenter(),
            text = { res, args -> "«R$res»:${args.joinToString()}" },
        ).handle(outcome, ProtocolKind.OPENAI_COMPLETIONS, "", "t1")
        assertTrue(result is HandledResult.Error)
        assertTrue((result as HandledResult.Error).message.contains("bad"))
    }
}
