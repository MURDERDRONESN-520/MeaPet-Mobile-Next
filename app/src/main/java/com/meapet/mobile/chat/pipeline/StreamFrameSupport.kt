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

import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.SseEvent
import com.meapet.mobile.client.isEventStream
import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.client.model.ProtocolKind
import com.meapet.mobile.client.model.StreamProblem
import com.meapet.mobile.client.model.streamObject
import com.meapet.mobile.client.model.streamProblem
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 协议事件不能当 HTTP 200 成功，也不要把 EOF 伪造成 [DONE]。 */
internal class StreamProtocolException(val problem: StreamProblem) : Exception()

internal object StreamFrameSupport {
    suspend fun stream(
        request: FrozenRequest,
        onFrame: (ResponseFrame) -> Unit,
        receive: suspend ((SseEvent) -> Unit) -> HttpResponse,
    ): HttpResponse {
        val decoder = requireNotNull(request.adapter.newStreamDecoder())
        var receivedEvent = false
        val response = receive { event ->
            receivedEvent = true
            val delta = decoder.decode(event.data, event.name)
            if (delta.failed) throw StreamProtocolException(StreamProblem.FAILED)
            if (delta.incomplete) throw StreamProtocolException(StreamProblem.INCOMPLETE)
            if (delta.content != null || delta.reasoning != null) {
                onFrame(ResponseFrame(text = delta.content, reasoning = delta.reasoning, isFinal = false))
            }
        }
        if (response.statusCode !in 200..299) return response

        if (receivedEvent || response.contentType.isEventStream()) {
            val final = decoder.snapshot()
            if (!final.done || final.incomplete) throw StreamProtocolException(StreamProblem.INCOMPLETE)
            onFrame(ResponseFrame(toolCalls = final.toolCalls, promptTokens = final.promptTokens))
        } else {
            // 合法的非 SSE JSON 回退，包括 tool-only 响应；不能把半截 SSE 当完整 JSON。
            onFrame(completeJsonFrame(request, response.bodyAsText()))
        }
        return response
    }

    fun completeJsonFrame(request: FrozenRequest, raw: String): ResponseFrame {
        val body = raw.trim().removePrefix("\uFEFF")
        val root = streamObject(body) ?: throw StreamProtocolException(StreamProblem.INCOMPLETE)
        val kind = request.adapter.kind
        streamProblem(kind, null, root)?.let { throw StreamProtocolException(it) }
        val status = (root["status"] as? JsonPrimitive)?.contentOrNull
        if (kind == ProtocolKind.OPENAI_RESPONSES && status != null && status != "completed") {
            throw StreamProtocolException(StreamProblem.INCOMPLETE)
        }
        // Parser 对空答复继续沿用原有错误文案；只允许协议形状正确的完整 JSON 到达它。
        val shape = when (kind) {
            ProtocolKind.OPENAI_COMPLETIONS -> "choices"
            ProtocolKind.OPENAI_RESPONSES -> "output"
            ProtocolKind.ANTHROPIC_MESSAGES -> "content"
            ProtocolKind.GOOGLE_GENERATIVE_AI -> "candidates"
        }
        if (root[shape] !is kotlinx.serialization.json.JsonArray) {
            throw StreamProtocolException(StreamProblem.INCOMPLETE)
        }
        val calls = ApiResponse.chatToolCallsFor(kind, body)
        if (calls.any { it.id.isBlank() || it.name.isBlank() || streamObject(it.argumentsJson) == null }) {
            throw StreamProtocolException(StreamProblem.INCOMPLETE)
        }
        return ResponseFrame(rawBody = body)
    }
}
