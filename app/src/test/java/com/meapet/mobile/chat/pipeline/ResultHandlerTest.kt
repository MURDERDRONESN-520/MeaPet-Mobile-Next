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

import com.meapet.mobile.R
import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ResultHandler 独立验收：喂真实响应样本（reasoning/tool_calls/空正文/401/取消）。 */
class ResultHandlerTest {

    /** 桩解析器（JVM 测试无 Context）：失败文案的分支对错由资源 id 钉，正文字样归资源值看管。 */
    private fun stubText(res: Int, args: Array<out Any?>): String = "«R$res»:${args.joinToString()}"

    private fun handler(recorded: MutableList<HandledResult>? = null): DefaultResultHandler =
        DefaultResultHandler(
            parser = DefaultResponseParser(),
            validator = DefaultReasoningValidator(),
            projector = DefaultResultProjector(
                persist = { r, _ -> recorded?.add(r) },
                live = { _, _ -> },
            ),
            presenter = DefaultErrorPresenter(),
            text = ::stubText,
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
    fun `空正文报Error钉空正文判语`() = runTest {
        val r = handler().handle(
            frame("""{"choices":[{"message":{"content":""}}]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "", "t1",
        )
        assertTrue(r is HandledResult.Error)
        // error-passthrough A4：判语走 i18n 资源（旧写法是硬编码中文串，不走 resolver）
        assertEquals(
            "«R${R.string.api_error_no_content}»:",
            (r as HandledResult.Error).message,
        )
    }

    @Test
    fun `只出思考判ReasoningOnly不是空正文`() = runTest {
        val r = handler().handle(
            frame("""{"choices":[{"message":{"content":"","reasoning_content":"想了很久但没写完"}}]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "medium", "t1",
        )
        assertTrue(r is HandledResult.Error)
        // 思考型模型被上下文/输出上限截断时只出 reasoning——判语必须与「正文真空」分开
        assertEquals(
            "«R${R.string.api_error_reasoning_only}»:",
            (r as HandledResult.Error).message,
        )
    }

    @Test
    fun `末帧声明撞上限时优先报截断判语`() = runTest {
        // DSH FinishReasonMap 口径：网关明说 length/max_tokens 时它比「只出思考」「正文真空」更准
        val r = handler().handle(
            frame("""{"choices":[{"message":{"content":"","reasoning_content":"想了很久"},"finish_reason":"length"}]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "medium", "t1",
        )
        assertTrue(r is HandledResult.Error)
        assertEquals(
            "«R${R.string.api_error_max_tokens}»:",
            (r as HandledResult.Error).message,
        )
    }

    @Test
    fun `结构异常判NoChoices且带上网关原文`() = runTest {
        val r = handler().handle(
            frame("""{"error":{"message":"backend overloaded"},"choices":[]}"""),
            ProtocolKind.OPENAI_COMPLETIONS, "", "t1",
        )
        assertTrue(r is HandledResult.Error)
        val msg = (r as HandledResult.Error).message
        assertTrue("实际=$msg", msg.contains(R.string.api_error_no_choices.toString()))
        // classifier 口径：有网关原文就拼进判语（api_error_detail_fmt 的桩形状）
        assertTrue("实际=$msg", msg.contains("backend overloaded"))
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
