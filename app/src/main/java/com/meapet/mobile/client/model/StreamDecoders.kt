package com.meapet.mobile.client.model

import com.meapet.mobile.chat.tools.ToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 四协议 SSE delta 解码器（对齐 DSH `llm-deepseek/translate.ts:111-179` 的 StreamChunk）。
 *
 * 每个 decoder 是有状态的：持有正文/思考的累积缓冲与工具按 index 拼装的中间态，
 * `decode(payload)` 返回**本次增量为单位**的 [StreamDelta]；末帧 [StreamDelta.done] 时
 * 带出完整 tool_calls 与 usage。transport 把每个 delta 转成一个 `ResponseFrame(isFinal=false)`，
 * 末尾补 `isFinal=true` 帧——底层即多帧 Flow（表层是否逐字上屏另议）。
 */
data class StreamDelta(
    val content: String? = null,
    val reasoning: String? = null,
    val toolCalls: List<ToolCall> = emptyList(),
    val promptTokens: Int? = null,
    val done: Boolean = false,
)

interface StreamDecoder {
    fun decode(payload: String): StreamDelta
}

object StreamDecoders {
    fun forKind(kind: ProtocolKind): StreamDecoder? = when (kind) {
        ProtocolKind.OPENAI_COMPLETIONS -> OpenAiCompletionsStreamDecoder()
        ProtocolKind.OPENAI_RESPONSES -> OpenAiResponsesStreamDecoder()
        ProtocolKind.ANTHROPIC_MESSAGES -> AnthropicStreamDecoder()
        ProtocolKind.GOOGLE_GENERATIVE_AI -> GoogleStreamDecoder()
    }
}

private val streamJson = Json { ignoreUnknownKeys = true }
private fun obj(s: String): JsonObject? = runCatching { streamJson.parseToJsonElement(s).jsonObject }.getOrNull()
private fun JsonObject.str(k: String): String? = runCatching { this[k]?.jsonPrimitive?.contentOrNull }.getOrNull()
private fun JsonObject.arr(k: String): JsonArray? = runCatching { this[k]?.jsonArray }.getOrNull()
private fun JsonObject.obj(k: String): JsonObject? = runCatching { this[k]?.jsonObject }.getOrNull()

/** 工具按 index/item_id 拼装：id/name 取首次，arguments 逐片追加。 */
private class ToolAccumulator {
    private data class Slot(var id: String, var name: String, val args: StringBuilder)
    private val slots = LinkedHashMap<Any, Slot>()

    fun start(key: Any, id: String, name: String) {
        val slot = slots[key] ?: Slot(id, name, StringBuilder()).also { slots[key] = it }
        if (slot.id.isBlank() && id.isNotBlank()) slot.id = id
        if (slot.name.isBlank() && name.isNotBlank()) slot.name = name
    }

    fun appendArgs(key: Any, fragment: String) {
        val slot = slots[key] ?: Slot("", "", StringBuilder()).also { slots[key] = it }
        slot.args.append(fragment)
    }

    fun snapshot(): List<ToolCall> = slots.values.map { ToolCall(it.id, it.name, it.args.toString()) }
}

/** OpenAI Chat Completions：choices[0].delta + [DONE]。 */
private class OpenAiCompletionsStreamDecoder : StreamDecoder {
    private val tools = ToolAccumulator()
    private var tokens: Int? = null

    override fun decode(payload: String): StreamDelta {
        if (payload.trim() == "[DONE]") return StreamDelta(done = true, toolCalls = tools.snapshot(), promptTokens = tokens)
        val root = obj(payload) ?: return StreamDelta()
        root.arr("usage")?.let { /* 非数组，忽略 */ }
        root.obj("usage")?.str("prompt_tokens")?.toIntOrNull()?.let { tokens = it }
        val choice = root.arr("choices")?.firstOrNull()?.jsonObject ?: return StreamDelta()
        val delta = choice.obj("delta") ?: return StreamDelta()
        val content = delta.str("content")
        val reasoning = delta.str("reasoning_content") ?: delta.str("reasoning")
        delta.arr("tool_calls")?.forEach { tc ->
            val o = tc.jsonObject
            val key = o.str("index")?.toIntOrNull() ?: o.str("id") ?: o.toString()
            val fn = o.obj("function")
            tools.start(key, o.str("id") ?: "", fn?.str("name") ?: "")
            fn?.str("arguments")?.let { tools.appendArgs(key, it) }
        }
        return StreamDelta(content = content, reasoning = reasoning)
    }
}

/** OpenAI Responses：response.*.delta 事件流 + output_item.done 带完整 function_call。 */
private class OpenAiResponsesStreamDecoder : StreamDecoder {
    private val tools = ToolAccumulator()
    private var tokens: Int? = null

    override fun decode(payload: String): StreamDelta {
        val root = obj(payload) ?: return StreamDelta()
        when (root.str("type")) {
            "response.output_text.delta" -> return StreamDelta(content = root.str("delta"))
            "response.reasoning_summary_text.delta", "response.reasoning_delta" ->
                return StreamDelta(reasoning = root.str("delta"))
            "response.function_call_arguments.delta" -> {
                tools.appendArgs(root.str("item_id") ?: "0", root.str("delta") ?: "")
                return StreamDelta()
            }
            "response.output_item.added", "response.output_item.done" -> {
                val item = root.obj("item") ?: return StreamDelta()
                if (item.str("type") == "function_call") {
                    val id = item.str("id") ?: item.str("call_id") ?: ""
                    tools.start(id, id, item.str("name") ?: "")
                    item.str("arguments")?.takeIf { it.isNotBlank() }?.let { tools.appendArgs(id, it) }
                }
                return StreamDelta()
            }
            "response.completed" -> {
                root.obj("response")?.obj("usage")?.str("input_tokens")?.toIntOrNull()?.let { tokens = it }
                return StreamDelta(done = true, toolCalls = tools.snapshot(), promptTokens = tokens)
            }
        }
        // 另一类形状：直接带 output[] 的终帧
        root.arr("output")?.forEach { item ->
            val o = item.jsonObject
            if (o.str("type") == "function_call") {
                val id = o.str("call_id") ?: o.str("id") ?: ""
                tools.start(id, id, o.str("name") ?: "")
                o.str("arguments")?.let { tools.appendArgs(id, it) }
            }
        }
        if (root.str("status") == "completed") return StreamDelta(done = true, toolCalls = tools.snapshot())
        return StreamDelta()
    }
}

/** Anthropic Messages：content_block_delta + message_stop。 */
private class AnthropicStreamDecoder : StreamDecoder {
    private val tools = ToolAccumulator()
    private var currentToolKey: Any = 0
    private var tokens: Int? = null

    override fun decode(payload: String): StreamDelta {
        val root = obj(payload) ?: return StreamDelta()
        when (root.str("type")) {
            "message_start" -> {
                root.obj("message")?.obj("usage")?.str("input_tokens")?.toIntOrNull()?.let { tokens = it }
                return StreamDelta()
            }
            "content_block_start" -> {
                val block = root.obj("content_block") ?: return StreamDelta()
                if (block.str("type") == "tool_use") {
                    currentToolKey = root.str("index")?.toIntOrNull() ?: currentToolKey
                    tools.start(currentToolKey, block.str("id") ?: "", block.str("name") ?: "")
                }
                return StreamDelta()
            }
            "content_block_delta" -> {
                val d = root.obj("delta") ?: return StreamDelta()
                return when (d.str("type")) {
                    "text_delta" -> StreamDelta(content = d.str("text"))
                    "thinking_delta" -> StreamDelta(reasoning = d.str("thinking"))
                    "input_json_delta" -> {
                        tools.appendArgs(currentToolKey, d.str("partial_json") ?: "")
                        StreamDelta()
                    }
                    else -> StreamDelta()
                }
            }
            "message_delta" -> {
                root.obj("delta")?.obj("usage")?.str("input_tokens")?.toIntOrNull()?.let { tokens = it }
                return StreamDelta()
            }
            "message_stop" -> return StreamDelta(done = true, toolCalls = tools.snapshot(), promptTokens = tokens)
        }
        return StreamDelta()
    }
}

/** Google Generative AI：candidates[].content.parts[] + finishReason。 */
private class GoogleStreamDecoder : StreamDecoder {
    private var tokens: Int? = null

    override fun decode(payload: String): StreamDelta {
        val root = obj(payload) ?: return StreamDelta()
        root.obj("usageMetadata")?.str("promptTokenCount")?.toIntOrNull()?.let { tokens = it }
        var content: String? = null
        var reasoning: String? = null
        var done = false
        val tools = ToolAccumulator()
        root.arr("candidates")?.forEach { c ->
            val candidate = c.jsonObject
            if (candidate.str("finishReason") != null) done = true
            candidate.obj("content")?.arr("parts")?.forEach { p ->
                val part = p.jsonObject
                if (part.str("thought") == "true") {
                    reasoning = (reasoning.orEmpty() + (part.str("text") ?: ""))
                } else {
                    content = (content.orEmpty() + (part.str("text") ?: ""))
                }
                part.obj("functionCall")?.let { fn ->
                    val id = fn.str("name") ?: "0"
                    tools.start(id, id, fn.str("name") ?: "")
                    fn.toString().takeIf { it.isNotBlank() }?.let { tools.appendArgs(id, it) }
                }
            }
        }
        return StreamDelta(content, reasoning, tools.snapshot(), tokens, done)
    }
}
