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

import com.meapet.mobile.chat.tools.ToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 非 HTTP 错误：服务明确拒绝/失败，或者没有收到完整协议结束信号。 */
internal enum class StreamProblem { FAILED, INCOMPLETE }

/** 每次 decode 只返回本次增量；工具和 usage 由有状态的解码器另行聚合。 */
data class StreamDelta(
    val content: String? = null,
    val reasoning: String? = null,
    val toolCalls: List<ToolCall> = emptyList(),
    val promptTokens: Int? = null,
    val done: Boolean = false,
    // String code 使公开接口不暴露客户端内部的分类类型。
    val failed: Boolean = false,
    val incomplete: Boolean = false,
)

interface StreamDecoder {
    fun decode(payload: String, eventName: String? = null): StreamDelta
    /** 不把 EOF 伪造成 [DONE]；仅取已经累积的元数据。 */
    fun snapshot(): StreamDelta
}

object StreamDecoders {
    fun forKind(kind: ProtocolKind): StreamDecoder = when (kind) {
        ProtocolKind.OPENAI_COMPLETIONS -> OpenAiCompletionsStreamDecoder()
        ProtocolKind.OPENAI_RESPONSES -> OpenAiResponsesStreamDecoder()
        ProtocolKind.ANTHROPIC_MESSAGES -> AnthropicStreamDecoder()
        ProtocolKind.GOOGLE_GENERATIVE_AI -> GoogleStreamDecoder()
    }
}

private val streamJson = Json { ignoreUnknownKeys = true }
internal fun streamObject(text: String): JsonObject? =
    runCatching { streamJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.arr(k: String): JsonArray? = this[k] as? JsonArray
private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject

/** 识别 SSE event 和 JSON 两处的失败声明；后者也适用于兼容端点的完整 JSON。 */
internal fun streamProblem(kind: ProtocolKind, name: String?, root: JsonObject?): StreamProblem? {
    val type = root?.str("type")
    val status = root?.obj("response")?.str("status") ?: root?.str("status")
    if (name in failureEvents || type in failureEvents || root?.get("error")?.let { it.toString() != "null" } == true ||
        (kind == ProtocolKind.OPENAI_RESPONSES && status in failedStatuses)
    ) return StreamProblem.FAILED
    if (name == "response.incomplete" || type == "response.incomplete" ||
        (kind == ProtocolKind.OPENAI_RESPONSES && status == "incomplete")
    ) return StreamProblem.INCOMPLETE

    val choice = root?.arr("choices")?.firstOrNull() as? JsonObject
    val candidate = root?.arr("candidates")?.firstOrNull() as? JsonObject
    return when (kind) {
        ProtocolKind.OPENAI_COMPLETIONS -> when (choice?.str("finish_reason")) {
            "content_filter", "error", "cancelled", "canceled" -> StreamProblem.FAILED
            else -> null
        }
        ProtocolKind.ANTHROPIC_MESSAGES -> when (root?.obj("delta")?.str("stop_reason") ?: root?.str("stop_reason")) {
            "refusal", "error" -> StreamProblem.FAILED
            "pause_turn" -> StreamProblem.INCOMPLETE
            else -> null
        }
        ProtocolKind.GOOGLE_GENERATIVE_AI -> {
            val block = root?.obj("promptFeedback")?.str("blockReason")
            val finish = candidate?.str("finishReason")
            if ((!block.isNullOrBlank() && block != "BLOCK_REASON_UNSPECIFIED") ||
                (!finish.isNullOrBlank() && finish !in googleSuccess && finish != "FINISH_REASON_UNSPECIFIED")
            ) StreamProblem.FAILED else null
        }
        ProtocolKind.OPENAI_RESPONSES -> null
    }
}

private val failureEvents = setOf("error", "response.failed", "response.error", "response.cancelled", "response.canceled")
private val failedStatuses = setOf("failed", "cancelled", "canceled")
private val googleSuccess = setOf("STOP", "MAX_TOKENS")

/** 工具片段按 index/item_id 拼装；完整 arguments 快照覆盖增量，不重复追加。 */
private class ToolAccumulator {
    private data class Slot(var id: String, var name: String, val args: StringBuilder = StringBuilder())
    private val slots = LinkedHashMap<Any, Slot>()
    private fun slot(key: Any) = slots.getOrPut(key) { Slot("", "") }

    fun start(key: Any, id: String?, name: String?) {
        val slot = slot(key)
        if (!id.isNullOrBlank()) slot.id = id
        if (!name.isNullOrBlank()) slot.name = name
    }

    fun appendArgs(key: Any, fragment: String) { slot(key).args.append(fragment) }

    fun setArgs(key: Any, arguments: String) {
        slot(key).args.apply { clear(); append(arguments) }
    }

    fun snapshot(): List<ToolCall> = slots.values.map {
        ToolCall(it.id, it.name, it.args.toString().ifBlank { "{}" })
    }
}

private abstract class ProtocolStreamDecoder(private val kind: ProtocolKind) : StreamDecoder {
    protected var tokens: Int? = null
    protected val tools = ToolAccumulator()
    protected var done = false
    protected var hitOutputLimit = false

    final override fun decode(payload: String, eventName: String?): StreamDelta {
        val body = streamObject(payload)
        when (streamProblem(kind, eventName, body)) {
            StreamProblem.FAILED -> return StreamDelta(failed = true)
            StreamProblem.INCOMPLETE -> return StreamDelta(incomplete = true)
            null -> Unit
        }
        if (kind == ProtocolKind.OPENAI_COMPLETIONS && payload.trim() == "[DONE]") {
            done = true
            return snapshot()
        }
        return if (body == null) StreamDelta() else decodeJson(body, eventName)
    }

    protected abstract fun decodeJson(root: JsonObject, name: String?): StreamDelta

    override fun snapshot(): StreamDelta {
        val calls = tools.snapshot()
        val incompleteTools = calls.isNotEmpty() && (hitOutputLimit || calls.any {
            it.id.isBlank() || it.name.isBlank() || streamObject(it.argumentsJson) == null
        } || calls.map { it.id }.distinct().size != calls.size)
        return StreamDelta(toolCalls = calls, promptTokens = tokens, done = done, incomplete = incompleteTools)
    }
}

/** OpenAI Chat Completions：标准 [DONE]，兼容只发送 choice.finish_reason 的端点。 */
private class OpenAiCompletionsStreamDecoder : ProtocolStreamDecoder(ProtocolKind.OPENAI_COMPLETIONS) {
    override fun decodeJson(root: JsonObject, name: String?): StreamDelta {
        root.obj("usage")?.str("prompt_tokens")?.toIntOrNull()?.let { tokens = it }
        val choice = root.arr("choices")?.firstOrNull() as? JsonObject ?: return StreamDelta()
        val delta = choice.obj("delta")
        delta?.arr("tool_calls")?.forEach { tc ->
            val o = tc as? JsonObject ?: return@forEach
            val key = o.str("index")?.toIntOrNull() ?: o.str("id") ?: 0
            val fn = o.obj("function")
            tools.start(key, o.str("id"), fn?.str("name"))
            fn?.str("arguments")?.let { tools.appendArgs(key, it) }
        }
        val finish = choice.str("finish_reason")
        if (finish in setOf("stop", "length", "tool_calls", "function_call")) done = true
        if (finish == "length") hitOutputLimit = true
        val content = delta?.str("content")
        val reasoning = delta?.str("reasoning_content") ?: delta?.str("reasoning")
        return if (done) snapshot().copy(content = content, reasoning = reasoning)
        else StreamDelta(content = content, reasoning = reasoning)
    }
}

/** OpenAI Responses：response.completed 或兼容的 completed 快照才是正常终止。 */
private class OpenAiResponsesStreamDecoder : ProtocolStreamDecoder(ProtocolKind.OPENAI_RESPONSES) {
    private var seenText = false
    private var seenReasoning = false
    private val toolKeysByIndex = mutableMapOf<Int, String>()

    private fun rememberItem(item: JsonObject, index: Int?, full: Boolean) {
        if (item.str("type") != "function_call") return
        val key = item.str("id") ?: index?.let(toolKeysByIndex::get) ?: item.str("call_id") ?: return
        index?.let { toolKeysByIndex[it] = key }
        tools.start(key, item.str("call_id") ?: item.str("id"), item.str("name"))
        item.str("arguments")?.takeIf { full || it.isNotEmpty() }?.let { tools.setArgs(key, it) }
    }

    override fun decodeJson(root: JsonObject, name: String?): StreamDelta {
        when (root.str("type") ?: name) {
            "response.output_text.delta", "response.refusal.delta" -> {
                val text = root.str("delta")
                if (!text.isNullOrEmpty()) seenText = true
                return StreamDelta(content = text)
            }
            "response.reasoning_summary_text.delta", "response.reasoning_delta" -> {
                val thinking = root.str("delta")
                if (!thinking.isNullOrEmpty()) seenReasoning = true
                return StreamDelta(reasoning = thinking)
            }
            "response.function_call_arguments.delta", "response.function_call_arguments.done" -> {
                val key = root.str("item_id") ?: root.str("output_index")?.toIntOrNull()?.let(toolKeysByIndex::get)
                if (key != null) {
                    root.str("delta")?.let { tools.appendArgs(key, it) }
                    root.str("arguments")?.let { tools.setArgs(key, it) }
                }
                return StreamDelta()
            }
            "response.output_item.added", "response.output_item.done" -> {
                root.obj("item")?.let { rememberItem(it, root.str("output_index")?.toIntOrNull(), root.str("type") == "response.output_item.done") }
                return StreamDelta()
            }
        }
        val completed = (root.str("type") ?: name) == "response.completed"
        val response = root.obj("response") ?: root
        if (completed || response.str("status") == "completed") {
            if (!done) {
                response.arr("output")?.forEachIndexed { index, item ->
                    (item as? JsonObject)?.let { rememberItem(it, index, true) }
                }
                done = true
                tokens = response.obj("usage")?.str("input_tokens")?.toIntOrNull()
                return snapshot().copy(
                    content = if (seenText) null else OpenAiResponsesAdapter.parseContent(response.toString()),
                    reasoning = if (seenReasoning) null else OpenAiResponsesAdapter.parseReasoning(response.toString()),
                )
            }
            return snapshot()
        }
        return StreamDelta()
    }
}

/** Anthropic Messages：只有真实 message_stop 才可结束；message_delta 仍是中间事件。 */
private class AnthropicStreamDecoder : ProtocolStreamDecoder(ProtocolKind.ANTHROPIC_MESSAGES) {
    override fun decodeJson(root: JsonObject, name: String?): StreamDelta = when (root.str("type") ?: name) {
        "message_start" -> {
            root.obj("message")?.obj("usage")?.str("input_tokens")?.toIntOrNull()?.let { tokens = it }
            StreamDelta()
        }
        "content_block_start" -> {
            val key = root.str("index")?.toIntOrNull() ?: 0
            val block = root.obj("content_block")
            if (block?.str("type") == "tool_use") {
                tools.start(key, block.str("id"), block.str("name"))
                block.obj("input")?.takeIf { it.isNotEmpty() }?.let { tools.setArgs(key, it.toString()) }
            }
            StreamDelta()
        }
        "content_block_delta" -> root.obj("delta")?.let { d ->
            when (d.str("type")) {
                "text_delta" -> StreamDelta(content = d.str("text"))
                "thinking_delta" -> StreamDelta(reasoning = d.str("thinking"))
                "input_json_delta" -> {
                    d.str("partial_json")?.let { tools.appendArgs(root.str("index")?.toIntOrNull() ?: 0, it) }
                    StreamDelta()
                }
                else -> StreamDelta()
            }
        } ?: StreamDelta()
        "message_delta" -> {
            (root.obj("usage") ?: root.obj("delta")?.obj("usage"))?.str("input_tokens")?.toIntOrNull()?.let { tokens = it }
            if (root.obj("delta")?.str("stop_reason") == "max_tokens") hitOutputLimit = true
            StreamDelta()
        }
        "message_stop" -> {
            done = true
            snapshot()
        }
        else -> StreamDelta()
    }
}

/** Google alt=sse：候选正文和函数调用可能在结束帧之前分开到达。 */
private class GoogleStreamDecoder : ProtocolStreamDecoder(ProtocolKind.GOOGLE_GENERATIVE_AI) {
    private val idPrefix = java.util.UUID.randomUUID().toString()
    private var nextTool = 0

    override fun decodeJson(root: JsonObject, name: String?): StreamDelta {
        root.obj("usageMetadata")?.str("promptTokenCount")?.toIntOrNull()?.let { tokens = it }
        val candidate = root.arr("candidates")?.firstOrNull() as? JsonObject ?: return StreamDelta()
        val finish = candidate.str("finishReason")
        if (finish in googleSuccess) done = true
        if (finish == "MAX_TOKENS") hitOutputLimit = true
        val content = StringBuilder()
        val reasoning = StringBuilder()
        candidate.obj("content")?.arr("parts")?.forEach { p ->
            val part = p as? JsonObject ?: return@forEach
            part.str("text")?.let { if (part.str("thought") == "true") reasoning.append(it) else content.append(it) }
            part.obj("functionCall")?.let { fn ->
                val id = fn.str("id") ?: "google-$idPrefix-${nextTool++}"
                tools.start(id, id, fn.str("name"))
                fn.obj("args")?.let { tools.setArgs(id, it.toString()) }
            }
        }
        return snapshot().copy(
            content = content.toString().takeIf { it.isNotEmpty() },
            reasoning = reasoning.toString().takeIf { it.isNotEmpty() },
        )
    }
}
