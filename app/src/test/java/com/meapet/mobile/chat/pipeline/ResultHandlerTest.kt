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

import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ResultHandler 独立验收：喂真实响应样本（reasoning/tool_calls/空正文/401/取消）。 */
class ResultHandlerTest {

    private fun handler(recorded: MutableList<HandledResult>? = null): DefaultResultHandler =
        DefaultResultHandler(
            parser = DefaultResponseParser(),
            validator = DefaultReasoningValidator(),
            projector = DefaultResultProjector(
                persist = { r, _ -> recorded?.add(r) },
                live = { _, _ -> },
            ),
            presenter = DefaultErrorPresenter(),
        )

    private fun frame(body: String) = RequestOutcome.Success(
        flowOf(ResponseFrame(isFinal = true, rawBody = body))
    )

    @Test
    fun `正常正文解析为Assistant`() = runTest {
        val r = handler().handle(
            frame("""{"choices":[{"message":{"content":"你好"}}]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "", "t1",
        )
        assertTrue(r is HandledResult.Assistant)
        assertEquals("你好", (r as HandledResult.Assistant).content)
    }

    @Test
    fun `reasoning_content被提取且互校`() = runTest {
        val r = handler().handle(
            frame("""{"choices":[{"message":{"content":"OK","reasoning_content":"思考中"}}]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "medium", "t1",
        ) as HandledResult.Assistant
        assertEquals("思考中", r.reasoning)
    }

    @Test
    fun `声明档位但无reasoning不谎报`() = runTest {
        val r = handler().handle(
            frame("""{"choices":[{"message":{"content":"OK"}}]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "high", "t1",
        ) as HandledResult.Assistant
        assertEquals(null, r.reasoning)
    }

    @Test
    fun `tool_calls解析为ToolCalls`() = runTest {
        val r = handler().handle(
            frame("""{"choices":[{"message":{"content":"","tool_calls":[{"id":"c1","function":{"name":"get_weather","arguments":"{}"}}]}}]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "", "t1",
        )
        assertTrue(r is HandledResult.ToolCalls)
        assertEquals("get_weather", (r as HandledResult.ToolCalls).calls.first().name)
    }

    @Test
    fun `空正文报Error`() = runTest {
        val r = handler().handle(
            frame("""{"choices":[{"message":{"content":""}}]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "", "t1",
        )
        assertTrue(r is HandledResult.Error)
    }

    @Test
    fun `401失败映射Error且只走live不落durable`() = runTest {
        val recorded = mutableListOf<HandledResult>()
        val failure = RequestOutcome.Failure(FailureKind.HTTP_4XX, "Key 无效", 401)
        val r = handler(recorded).handle(failure, ProtocolKind.OPENAI_COMPLETIONS, "", "t1")
        assertTrue(r is HandledResult.Error)
        assertEquals("Key 无效", (r as HandledResult.Error).message)
        assertTrue("错误不应落 durable", recorded.isEmpty())
    }

    @Test
    fun `取消映射Cancelled`() = runTest {
        val r = handler().handle(RequestOutcome.Cancelled("turn canceled"), ProtocolKind.OPENAI_COMPLETIONS, "", "t1")
        assertTrue(r is HandledResult.Cancelled)
    }
}
