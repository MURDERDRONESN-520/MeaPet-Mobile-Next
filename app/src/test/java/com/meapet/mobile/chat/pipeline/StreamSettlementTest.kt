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

package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.R
import com.meapet.mobile.chat.tools.ChatToolLoop
import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.chat.tools.ToolRegistry
import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.SseEvent
import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 流式提交边界：所有输入都来自内存 Fake，不访问网络。 */
class StreamSettlementTest {
    private val sse = HttpResponse(200, ByteArray(0), "text/event-stream; charset=utf-8")

    private class FakeEngine(
        private val script: (Int, (SseEvent) -> Unit) -> HttpResponse,
    ) : HttpClientEngine {
        var attempts = 0
            private set

        override suspend fun execute(request: HttpRequest): HttpResponse = error("expected the streaming entry point")
        override suspend fun stream(request: HttpRequest, onEvent: (SseEvent) -> Unit): HttpResponse =
            script(++attempts, onEvent)
        override fun close() = Unit
    }

    private fun text(res: Int, args: Array<out Any?>): String = when (res) {
        R.string.api_error_stream_failed -> "protocol failure"
        R.string.api_error_stream_incomplete -> "protocol incomplete"
        else -> "HTTP error ${args.firstOrNull()}"
    }

    private fun executor(kind: ProtocolKind, engine: FakeEngine, clientBacked: Boolean = true): RequestExecutor {
        val transport = if (clientBacked) {
            ClientBackedRequestTransport {
                OpenAiCompatibleClient("", "https://unused.invalid/v1", ::text, engine, kind)
            }
        } else {
            DefaultRequestTransport(engine)
        }
        return DefaultRequestExecutor(
            assembler = DefaultRequestAssembler(),
            transport = transport,
            classifier = DefaultResponseClassifier(::text),
            observer = DefaultRequestObserver(),
            retryPolicy = DefaultRetryPolicy(maxRetries = 2),
        )
    }

    private suspend fun run(
        executor: RequestExecutor,
        kind: ProtocolKind,
        onPreview: ((String?) -> Unit)? = null,
    ): RequestOutcome = executor.execute(
        protocol = kind, model = "m", provider = "p", apiKey = "", baseUrl = "https://unused.invalid/v1",
        messages = emptyList(), temperature = null, maxTokens = null, tools = null, effort = "",
        compat = null, turnId = "turn", stream = true, onPreview = onPreview,
    )

    private suspend fun settle(
        outcome: RequestOutcome,
        kind: ProtocolKind,
        persisted: MutableList<HandledResult>,
    ): HandledResult = DefaultResultHandler(
        parser = DefaultResponseParser(),
        validator = DefaultReasoningValidator(),
        projector = DefaultResultProjector({ result, _ -> persisted += result }, { _, _ -> }),
        presenter = DefaultErrorPresenter(),
        text = { res, args -> "«R$res»:${args.joinToString()}" },
    ).handle(outcome, kind, "", "turn")

    private fun successEvents(kind: ProtocolKind): List<SseEvent> = when (kind) {
        ProtocolKind.OPENAI_COMPLETIONS -> listOf(
            SseEvent("""{"choices":[{"delta":{"content":"答"},"finish_reason":null}]}"""),
            SseEvent("""{"choices":[{"delta":{},"finish_reason":"stop"}]}"""),
            SseEvent("""{"choices":[],"usage":{"prompt_tokens":5}}"""),
            SseEvent("[DONE]"),
        )
        ProtocolKind.OPENAI_RESPONSES -> listOf(
            SseEvent("""{"delta":"答"}""", "response.output_text.delta"),
            SseEvent("""{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":5},"output":[{"type":"message","content":[{"type":"output_text","text":"答"}]}]}}"""),
        )
        ProtocolKind.ANTHROPIC_MESSAGES -> listOf(
            SseEvent("""{"type":"content_block_delta","delta":{"type":"text_delta","text":"答"}}"""),
            SseEvent("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"input_tokens":5}}"""),
            SseEvent("""{"type":"message_stop"}"""),
        )
        ProtocolKind.GOOGLE_GENERATIVE_AI -> listOf(
            SseEvent("""{"candidates":[{"index":0,"content":{"parts":[{"text":"答"}]}}]}"""),
            SseEvent("""{"candidates":[{"index":0,"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":5}}"""),
        )
    }

    @Test
    fun `自定义传输只发增量帧不返回可提交结果`() = runTest {
        val kind = ProtocolKind.OPENAI_COMPLETIONS
        val transport = object : RequestTransport {
            override suspend fun send(request: FrozenRequest): HttpResponse = error("expected streaming")
            override suspend fun stream(request: FrozenRequest, onFrame: (ResponseFrame) -> Unit): HttpResponse {
                onFrame(ResponseFrame(text = "只有半截", isFinal = false))
                return sse
            }
            override fun close() = Unit
        }
        val executor = DefaultRequestExecutor(
            assembler = DefaultRequestAssembler(), transport = transport,
            classifier = DefaultResponseClassifier(::text), observer = DefaultRequestObserver(),
        )
        val persisted = mutableListOf<HandledResult>()
        val previews = mutableListOf<String?>()
        val result = run(executor, kind) { previews += it } as RequestOutcome.Failure
        assertEquals(FailureKind.STREAM_PROTOCOL, result.kind)
        assertEquals(listOf("只有半截", null), previews)
        assertTrue(settle(result, kind, persisted) is HandledResult.Error)
        assertTrue(persisted.isEmpty())
    }

    @Test
    fun `四协议正常终态只落一次正文且保留末帧用量`() = runTest {
        for (kind in ProtocolKind.entries) {
            val engine = FakeEngine { _, emit -> successEvents(kind).forEach(emit); sse }
            val persisted = mutableListOf<HandledResult>()
            val outcome = run(executor(kind, engine), kind)
            assertTrue("$kind should settle", outcome is RequestOutcome.Success)
            val result = settle(outcome, kind, persisted) as HandledResult.Assistant
            assertEquals(kind.name, "答", result.content)
            assertEquals(kind.name, 5, result.promptTokens)
            assertEquals(kind.name, listOf(result), persisted)
            assertEquals(kind.name, 1, engine.attempts)
        }
    }

    @Test
    fun `四协议未等到真实结束事件的 EOF 不落助手历史`() = runTest {
        for (kind in ProtocolKind.entries) {
            val events = if (kind == ProtocolKind.ANTHROPIC_MESSAGES) successEvents(kind).dropLast(1)
                else successEvents(kind).take(1)
            val engine = FakeEngine { _, emit -> events.forEach(emit); sse }
            val persisted = mutableListOf<HandledResult>()
            val outcome = run(executor(kind, engine, clientBacked = false), kind) as RequestOutcome.Failure
            assertEquals(kind.name, FailureKind.STREAM_PROTOCOL, outcome.kind)
            assertEquals(kind.name, "protocol incomplete", outcome.message)
            assertTrue(settle(outcome, kind, persisted) is HandledResult.Error)
            assertTrue(kind.name, persisted.isEmpty())
            assertEquals(kind.name, 1, engine.attempts)
        }
    }

    @Test
    fun `协议失败覆盖已经收到的正文或 Completions 的结束信号`() = runTest {
        val errors = mapOf(
            ProtocolKind.OPENAI_COMPLETIONS to SseEvent("""{"error":{"type":"server_error"}}"""),
            ProtocolKind.OPENAI_RESPONSES to SseEvent("""{"type":"response.failed","response":{"status":"failed"}}"""),
            ProtocolKind.ANTHROPIC_MESSAGES to SseEvent("""{}""", "error"),
            ProtocolKind.GOOGLE_GENERATIVE_AI to SseEvent("""{"candidates":[{"finishReason":"SAFETY"}]}"""),
        )
        for ((kind, error) in errors) {
            val engine = FakeEngine { _, emit ->
                val preceding = if (kind == ProtocolKind.OPENAI_COMPLETIONS) successEvents(kind).take(2)
                    else successEvents(kind).take(1)
                preceding.forEach(emit)
                emit(error)
                sse
            }
            val persisted = mutableListOf<HandledResult>()
            val outcome = run(executor(kind, engine), kind) as RequestOutcome.Failure
            assertEquals(kind.name, FailureKind.STREAM_PROTOCOL, outcome.kind)
            assertEquals(kind.name, "protocol failure", outcome.message)
            assertTrue(settle(outcome, kind, persisted) is HandledResult.Error)
            assertTrue(kind.name, persisted.isEmpty())
            assertEquals(kind.name, 1, engine.attempts)
        }
    }

    @Test
    fun `Responses 工具结束快照覆盖参数增量而不产生重复工具`() = runTest {
        val kind = ProtocolKind.OPENAI_RESPONSES
        val events = listOf(
            SseEvent("""{"type":"response.output_text.delta","delta":"先处理"}"""),
            SseEvent("""{"type":"response.output_item.added","output_index":0,"item":{"id":"item_1","call_id":"call_1","type":"function_call","name":"test_tool","arguments":""}}"""),
            SseEvent("""{"type":"response.function_call_arguments.delta","item_id":"item_1","delta":"{\"x\":"}"""),
            SseEvent("""{"type":"response.function_call_arguments.delta","item_id":"item_1","delta":"1}"}"""),
            SseEvent("""{"type":"response.function_call_arguments.done","item_id":"item_1","arguments":"{\"x\":1}"}"""),
            SseEvent("""{"type":"response.output_item.done","output_index":0,"item":{"id":"item_1","call_id":"call_1","type":"function_call","name":"test_tool","arguments":"{\"x\":1}"}}"""),
            SseEvent("""{"type":"response.completed","response":{"status":"completed","output":[{"id":"item_1","call_id":"call_1","type":"function_call","name":"test_tool","arguments":"{\"x\":1}"}]}}"""),
        )
        val persisted = mutableListOf<HandledResult>()
        val engine = FakeEngine { _, emit -> events.forEach(emit); sse }
        val result = settle(run(executor(kind, engine), kind), kind, persisted) as HandledResult.ToolCalls
        assertEquals("先处理", result.content)
        val call = result.calls.single()
        assertEquals("call_1", call.id)
        assertEquals("test_tool", call.name)
        assertEquals("""{"x":1}""", call.argumentsJson)
        assertEquals(listOf(result), persisted)
    }

    @Test
    fun `Google 工具早于 STOP 到达时仍保留真正的 args`() = runTest {
        val kind = ProtocolKind.GOOGLE_GENERATIVE_AI
        val engine = FakeEngine { _, emit ->
            emit(SseEvent("""{"candidates":[{"content":{"parts":[{"functionCall":{"name":"test_tool","args":{"x":1}}}]}}]}"""))
            emit(SseEvent("""{"candidates":[{"finishReason":"STOP"}]}"""))
            sse
        }
        val persisted = mutableListOf<HandledResult>()
        val result = settle(run(executor(kind, engine), kind), kind, persisted) as HandledResult.ToolCalls
        val call = result.calls.single()
        assertTrue(call.id.isNotBlank())
        assertEquals("test_tool", call.name)
        assertEquals("""{"x":1}""", call.argumentsJson)
    }

    @Test
    fun `明确的 incomplete 或不完整的工具参数不能投影为成功`() = runTest {
        val responses = ProtocolKind.OPENAI_RESPONSES
        val completions = ProtocolKind.OPENAI_COMPLETIONS
        val explicitIncomplete = FakeEngine { _, emit ->
            emit(successEvents(responses).first())
            emit(SseEvent("""{"type":"response.incomplete","response":{"status":"incomplete"}}"""))
            sse
        }
        val unfinishedTool = FakeEngine { _, emit ->
            emit(SseEvent("""{"choices":[{"delta":{"content":"不应提交"}}]}"""))
            emit(SseEvent("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"test_tool","arguments":"{"}}]}}]}"""))
            emit(SseEvent("""{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"""))
            emit(SseEvent("[DONE]"))
            sse
        }
        for ((kind, engine) in listOf(responses to explicitIncomplete, completions to unfinishedTool)) {
            val persisted = mutableListOf<HandledResult>()
            val outcome = run(executor(kind, engine), kind) as RequestOutcome.Failure
            assertEquals("protocol incomplete", outcome.message)
            assertTrue(settle(outcome, kind, persisted) is HandledResult.Error)
            assertTrue(persisted.isEmpty())
        }
    }

    @Test
    fun `没有协议终态的工具轮不会执行工具或发布完成的片段`() = runTest {
        val kind = ProtocolKind.OPENAI_COMPLETIONS
        val engine = FakeEngine { _, emit ->
            emit(SseEvent("""{"choices":[{"delta":{"content":"草稿"}}]}"""))
            emit(SseEvent("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"test_tool","arguments":"{}"}}]}}]}"""))
            sse
        }
        var toolCalls = 0
        var transcriptEvents = 0
        var visibleFragments = 0
        val tool = object : Tool {
            override val name = "test_tool"
            override val schema = buildJsonObject { put("name", "test_tool") }
            override suspend fun execute(argumentsJson: String): String {
                toolCalls++
                return "{}"
            }
        }
        val previews = mutableListOf<String?>()
        val result = ChatToolLoop(executor(kind, engine), ToolRegistry(listOf(tool))).run(
            model = "m", messages = emptyList(), temperature = null, maxTokens = null,
            onTranscript = { transcriptEvents++ }, onVisibleFragment = { visibleFragments++ },
            onPreview = { previews += it },
        )
        assertEquals(FailureKind.STREAM_PROTOCOL, result.failure?.kind)
        assertEquals(listOf("草稿", null), previews)
        assertEquals(0, toolCalls)
        assertEquals(0, transcriptEvents)
        assertEquals(0, visibleFragments)
    }

    @Test
    fun `JSON 回退保留完整正文及工具但拒绝 failed 或伪 SSE`() = runTest {
        val completions = ProtocolKind.OPENAI_COMPLETIONS
        val responses = ProtocolKind.OPENAI_RESPONSES
        val body = """{"choices":[{"message":{"content":"完整回复"}}]}"""
        val toolBody = """{"status":"completed","output":[{"type":"function_call","call_id":"call_1","name":"test_tool","arguments":"{}"}]}"""
        val failedBody = """{"status":"failed","output":[{"type":"message","content":[{"text":"不应保留"}]}]}"""
        val persisted = mutableListOf<HandledResult>()
        fun json(raw: String) = FakeEngine { _, _ -> HttpResponse(200, raw.encodeToByteArray(), "application/json") }

        val text = settle(run(executor(completions, json(body)), completions), completions, persisted)
        assertEquals("完整回复", (text as HandledResult.Assistant).content)
        val tools = settle(run(executor(responses, json(toolBody)), responses), responses, persisted)
        assertEquals("call_1", (tools as HandledResult.ToolCalls).calls.single().id)
        assertEquals(listOf(text, tools), persisted)

        val failed = run(executor(responses, json(failedBody)), responses) as RequestOutcome.Failure
        assertEquals("protocol failure", failed.message)
        val fakeStream = FakeEngine { _, _ -> sse.copy(body = body.encodeToByteArray()) }
        val incomplete = run(executor(completions, fakeStream), completions) as RequestOutcome.Failure
        assertEquals("protocol incomplete", incomplete.message)
    }

    @Test
    fun `部分正文预览不跨 attempt 拼接且在成功失败取消时清除`() = runTest {
        val kind = ProtocolKind.OPENAI_COMPLETIONS
        val previews = mutableListOf<String?>()
        val persisted = mutableListOf<HandledResult>()
        val retrying = FakeEngine { attempt, emit ->
            if (attempt == 1) {
                emit(SseEvent("""{"choices":[{"delta":{"content":"旧稿"}}]}"""))
                assertEquals(listOf("旧稿"), previews)
                throw java.net.SocketTimeoutException("test timeout")
            }
            assertEquals(listOf("旧稿", null), previews)
            successEvents(kind).forEach(emit)
            sse
        }
        val outcome = run(executor(kind, retrying), kind) { previews += it }
        assertEquals(listOf("旧稿", null, "答", null), previews)
        assertTrue(persisted.isEmpty())
        val result = settle(outcome, kind, persisted) as HandledResult.Assistant
        assertEquals("答", result.content)
        assertEquals(listOf(result), persisted)

        for (cancel in listOf(false, true)) {
            previews.clear()
            val abandoning = FakeEngine { _, emit ->
                emit(successEvents(kind).first())
                assertEquals(listOf("答"), previews)
                if (cancel) throw CancellationException("test cancellation")
                sse
            }
            val ended = run(executor(kind, abandoning), kind) { previews += it }
            assertTrue(if (cancel) ended is RequestOutcome.Cancelled else ended is RequestOutcome.Failure)
            settle(ended, kind, persisted)
            assertEquals(listOf("答", null), previews)
            assertEquals(listOf(result), persisted)
            assertEquals(1, abandoning.attempts)
        }
    }

    @Test
    fun `HTTP 重试只提交成功 attempt 且取消不落库也不重试`() = runTest {
        val kind = ProtocolKind.OPENAI_COMPLETIONS
        val persisted = mutableListOf<HandledResult>()
        val retrying = FakeEngine { attempt, emit ->
            if (attempt == 1) HttpResponse(500, "{}".encodeToByteArray(), "application/json")
            else { successEvents(kind).forEach(emit); sse }
        }
        val result = settle(run(executor(kind, retrying), kind), kind, persisted)
        assertEquals("答", (result as HandledResult.Assistant).content)
        assertEquals(2, retrying.attempts)
        assertEquals(listOf(result), persisted)

        val cancelling = FakeEngine { _, emit ->
            emit(successEvents(kind).first())
            throw CancellationException("test cancellation")
        }
        val cancelled = run(executor(kind, cancelling), kind)
        assertTrue(cancelled is RequestOutcome.Cancelled)
        assertEquals(HandledResult.Cancelled, settle(cancelled, kind, persisted))
        assertFalse(persisted.isEmpty())
        assertEquals(listOf(result), persisted)
        assertEquals(1, cancelling.attempts)
    }
}
