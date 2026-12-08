/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 * Copyright (c) 2026 白喵喵喵喵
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

import android.util.Log
import com.meapet.mobile.core.runCatchingLog
import com.meapet.mobile.core.safeLogMessage
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * OpenAI 兼容 API 响应解析辅助函数。
 *
 * 与 [ApiRequest] 对应：仅做 JSON 结构解析，不定义任何业务领域数据类。
 * 调用方将 [com.meapet.mobile.client.OpenAiCompatibleClient] 返回的原始 JSON 传入即可。
 */
/**
 * 探测到的模型候选（对齐 dsh `LlmDiscoveredModel`）：端点披露多少填多少，
 * 缺字段保留 null（不猜、不填假值）。
 */
data class DiscoveredModel(
    val id: String,
    val name: String? = null,
    val contextWindow: Int? = null,
    val maxTokens: Int? = null,
)

object ApiResponse {

    private const val TAG = "ApiResponse"

    private val json = Json { ignoreUnknownKeys = true }

    // ── 协议声明驱动的分派入口（非 openai-completions 协议走这里） ──
    private fun adapter(protocol: ProtocolKind) = ProtocolAdapters.forKind(protocol)

    fun chatContentFor(protocol: ProtocolKind, body: String): String? = adapter(protocol).parseContent(body)
    fun chatReasoningFor(protocol: ProtocolKind, body: String): String? = adapter(protocol).parseReasoning(body)
    fun chatToolCallsFor(protocol: ProtocolKind, body: String): List<com.meapet.mobile.chat.tools.ToolCall> =
        adapter(protocol).parseToolCalls(body)
    fun promptTokensFor(protocol: ProtocolKind, body: String): Int? = adapter(protocol).parsePromptTokens(body)

    /**
     * 从 `/models` 响应提取模型候选（对齐 dsh discovery.ts 的探测解析）。
     * - 兼容 `data[].id` 与顶层数组；
     * - **name 缺省回退 id**（dsh: `label(name, display_name, displayName) ?? id`）——这是"自动填显示名"的关键；
     * - 容量按 dsh 的字段别名表读，只接受正整数（dsh capacity()）。
     */
    fun discoveredModels(body: String): List<DiscoveredModel> = try {
        val root = json.parseToJsonElement(body)
        val array: JsonArray = when (root) {
            is JsonObject -> root["data"] as? JsonArray ?: return emptyList()
            is JsonArray -> root
            else -> return emptyList()
        }
        array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = label(obj, "id") ?: return@mapNotNull null
            DiscoveredModel(
                id = id,
                // dsh 语义：name 缺省回退 id，保证模型卡有显示名
                name = label(obj, "name", "display_name", "displayName") ?: id,
                contextWindow = capacity(
                    obj, "contextWindow", "context_window", "context_length", "max_input_tokens"
                ) ?: (obj["limit"] as? JsonObject)?.let { capacity(it, "context") },
                maxTokens = capacity(
                    obj, "maxOutputTokens", "max_output_tokens", "maxTokens", "max_tokens"
                ) ?: (obj["limit"] as? JsonObject)?.let { capacity(it, "output") }
                    ?: (obj["top_provider"] as? JsonObject)?.let { capacity(it, "max_completion_tokens") },
            )
        }.distinctBy { it.id }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "discoveredModels parse failed: ${e.message}")
        emptyList()
    }

    /** 字符串字段：首个非空值（dsh label）。 */
    private fun label(obj: JsonObject, vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        obj[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** 容量字段：首个正整数（dsh capacity）。 */
    private fun capacity(obj: JsonObject, vararg keys: String): Int? = keys.firstNotNullOfOrNull { key ->
        obj[key]?.jsonPrimitive?.contentOrNull?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * 从 `/chat/completions` 响应提取 `usage.prompt_tokens`——**本次请求实际装进窗口的输入 token**，
     * 是上下文占用条的真实分子（成熟实现 Claude Code/OpenCode 同口径）。
     *
     * 兼容字段：标准 `prompt_tokens`；部分兼容端点用 `input_tokens` / `promptTokens`。
     * 缺 usage / 字段缺失 / 非整数一律 null——调用方回落本地估算，不伪造真值。
     */
    fun promptTokens(body: String): Int? = runCatchingLog(TAG) {
        val usage = json.parseToJsonElement(body).jsonObject["usage"]?.jsonObject ?: return@runCatchingLog null
        val raw = usage["prompt_tokens"] ?: usage["input_tokens"] ?: usage["promptTokens"]
            ?: return@runCatchingLog null
        val n = raw.jsonPrimitive.contentOrNull?.toLongOrNull() ?: return@runCatchingLog null
        if (n < 0 || n > Int.MAX_VALUE) null else n.toInt()
    }

    /**
     * 从 `/chat/completions` 响应中提取首个 choice 的 `message.content`。
     *
     * @return 消息文本；`choices` 为空、content 缺失或结构不符时返回 null
     */
    fun chatCompletionContent(body: String): String? = runCatchingLog(TAG) {
        json.parseToJsonElement(body).jsonObject["choices"]
            ?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")
            ?.jsonObject?.get("content")
            ?.jsonPrimitive?.contentOrNull
    }

    /**
     * 从首个 choice 的 `message.tool_calls` 解析工具调用；没有/结构不符返回空列表。
     * 工具循环据此决定是否执行工具并回灌结果。
     */
    fun toolCalls(body: String): List<com.meapet.mobile.chat.tools.ToolCall> = runCatchingLog(TAG) {
        json.parseToJsonElement(body).jsonObject["choices"]
            ?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")
            ?.jsonObject?.get("tool_calls")
            ?.jsonArray
            ?.mapNotNull { element ->
                val call = element.jsonObject
                val id = call["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val function = call["function"]?.jsonObject ?: return@mapNotNull null
                val name = function["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val args = function["arguments"]?.jsonPrimitive?.contentOrNull ?: "{}"
                com.meapet.mobile.chat.tools.ToolCall(id, name, args)
            }
    } ?: emptyList()

    /**
     * 首个 choice 是否只给了「思考」（`reasoning_content` / `reasoning`）而没有正文。
     *
     * 思考型模型（Qwen3 等）在上下文或 max_tokens 不足时会**只输出思考就被截断**，`content` 为空；
     * 这时报「响应中没有内容」会让用户以为是接口坏了。区分开来才能给出可操作的提示。
     */
    fun chatCompletionOnlyHasReasoning(body: String): Boolean = runCatchingLog(TAG) {
        val message = json.parseToJsonElement(body).jsonObject["choices"]
            ?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")
            ?.jsonObject ?: return@runCatchingLog false
        val reasoning = message["reasoning_content"]?.jsonPrimitive?.contentOrNull
            ?: message["reasoning"]?.jsonPrimitive?.contentOrNull
        val content = message["content"]?.jsonPrimitive?.contentOrNull
        !reasoning.isNullOrBlank() && content.isNullOrBlank()
    } ?: false

    /**
     * 从 `/models` 响应中提取模型 id 列表。
     *
     * 兼容常见 OpenAI 兼容网关：优先读 `data[].id`；若顶层是数组则直接读每项 `id`。
     * 结果去重、去空、按字母序排序。
     */
    fun modelIds(body: String): List<String> = try {
        val root = json.parseToJsonElement(body)
        val array: JsonArray = when (root) {
            is JsonObject -> root["data"] as? JsonArray ?: return emptyList()
            is JsonArray -> root
            else -> return emptyList()
        }
        array.mapNotNull { element ->
            (element as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
        }.distinct().sorted()
    } catch (e: CancellationException) {
        // 取消一律重抛（见 ErrorHandling.kt 约定），不能吞
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to parse model ids: ${e.safeLogMessage()}")
        emptyList()
    }

    /**
     * 从错误响应体里提取网关给出的具体错误说明。
     *
     * 兼容三种常见形态：
     * - `{"error":{"message":"Rate limit exceeded for model X"}}`（OpenAI 及多数兼容网关）
     * - `{"error":"invalid key"}`（部分自建代理直接给字符串）
     * - `{"message":"…"}`（少数网关不套 error）
     *
     * @return 去空白后的错误说明；结构不符、字段缺失或为空时返回 null
     */
    fun errorMessage(body: String): String? = try {
        val root = json.parseToJsonElement(body) as? JsonObject
        val detail = when (val err = root?.get("error")) {
            is JsonObject -> err["message"]?.jsonPrimitive?.contentOrNull
            is JsonPrimitive -> err.contentOrNull
            else -> null
        }   // 兼容 OpenAI 风格 error.message / message
            ?: root?.get("message")?.jsonPrimitive?.contentOrNull
            // NVIDIA NIM 等网关用顶层 detail（如模型下架："Function xxx: Not found"），
            // 漏掉会让用户只看到「接口地址不存在」而无从判断是模型下架。
            ?: root?.get("detail")?.jsonPrimitive?.contentOrNull
            ?: root?.get("title")?.jsonPrimitive?.contentOrNull
        detail?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: CancellationException) {
        // 取消一律重抛（见 ErrorHandling.kt 约定），不能吞
        throw e
    } catch (e: Exception) {
        // 错误体本身解析失败不值得再报错，调用方退回纯状态码文案即可
        null
    }
}
