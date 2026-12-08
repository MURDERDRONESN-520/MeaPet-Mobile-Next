/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 MuXue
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

import com.meapet.mobile.chat.pipeline.FrozenRequest
import com.meapet.mobile.chat.pipeline.StreamFrameSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 四协议 SSE delta 解析的独立验收（对齐 DSH translate.ts 的 StreamChunk）。 */
class StreamParserTest {

    @Test
    fun `openai-completions增量正文与工具拼接`() {
        val d = OpenAiCompletionsAdapter.newStreamDecoder()!!
        assertEquals("你", d.decode("""{"choices":[{"delta":{"content":"你"}}]}""").content)
        assertEquals("好", d.decode("""{"choices":[{"delta":{"content":"好"}}]}""").content)
        assertEquals("思", d.decode("""{"choices":[{"delta":{"reasoning_content":"思"}}]}""").reasoning)
        d.decode("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_search","arguments":"{\"q\":"}}]}}]}""")
        d.decode("""{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"天气\"}"}}]}}]}""")
        val done = d.decode("[DONE]")
        assertTrue(done.done)
        assertEquals(1, done.toolCalls.size)
        assertEquals("web_search", done.toolCalls[0].name)
        assertEquals("{\"q\":\"天气\"}", done.toolCalls[0].argumentsJson)
    }

    @Test
    fun `openai-responses增量文本与reasoning`() {
        val d = OpenAiResponsesAdapter.newStreamDecoder()!!
        assertEquals("A", d.decode("""{"type":"response.output_text.delta","delta":"A"}""").content)
        assertEquals("R", d.decode("""{"type":"response.reasoning_summary_text.delta","delta":"R"}""").reasoning)
        val done = d.decode("""{"type":"response.completed","response":{"usage":{"input_tokens":42}}}""")
        assertTrue(done.done)
        assertEquals(42, done.promptTokens)
    }

    @Test
    fun `anthropic内容块与工具输入增量`() {
        val d = AnthropicMessagesAdapter.newStreamDecoder()!!
        assertEquals("你好", d.decode("""{"type":"content_block_delta","delta":{"type":"text_delta","text":"你好"}}""").content)
        assertEquals("想", d.decode("""{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"想"}}""").reasoning)
        d.decode("""{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"t1","name":"calc"}}""")
        d.decode("""{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"a\":"}}""")
        d.decode("""{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"1}"}}""")
        val done = d.decode("""{"type":"message_stop"}""")
        assertTrue(done.done)
        assertEquals("calc", done.toolCalls.single().name)
        assertEquals("{\"a\":1}", done.toolCalls.single().argumentsJson)
    }

    @Test
    fun `google文本与思考分离及finishReason`() {
        val d = GoogleGenerativeAiAdapter.newStreamDecoder()!!
        val delta = d.decode("""{"candidates":[{"content":{"parts":[{"text":"回答"},{"text":"思考","thought":true}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":7}}""")
        assertEquals("回答", delta.content)
        assertEquals("思考", delta.reasoning)
        assertTrue(delta.done)
        assertEquals(7, delta.promptTokens)
    }

    @Test
    fun `google流式路径与completions流式字段`() {
        assertTrue(GoogleGenerativeAiAdapter.streamPath("m").contains("streamGenerateContent"))
        val body = OpenAiCompletionsAdapter.buildBody(
            model = "m", messages = emptyList(), temperature = null, maxTokens = null,
            tools = null, toolChoice = null, effort = "", compat = null, stream = true,
        )
        assertTrue(body.contains("\"stream\":true"))
    }

    @Test
    fun `非流式完整body回退rawBody路径`() {
        val request = FrozenRequest(
            adapter = OpenAiCompletionsAdapter, path = "", headers = emptyMap(),
            body = "", model = "m", provider = "p",
        )
        val body = """{"choices":[{"message":{"content":"完整回复"}}]}"""
        val frame = StreamFrameSupport.completeJsonFrame(request, body)
        assertEquals(body, frame.rawBody)
        assertTrue(frame.isFinal)
    }
}
