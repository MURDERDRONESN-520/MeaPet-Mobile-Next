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

/**
 * 2xx 响应里正文这一层的**可分辨结论**（error-passthrough）。
 *
 * 存在的理由：旧 `chatCompletionContent` 把「JSON 解析失败」「没有 choices」「正文真为空」
 * 「思考型模型只出了 reasoning 就被截断」全塌成同一个 null，调用点只能在 null 上写一句笼统判词
 * （「模型没有返回摘要」这类），四种不同事实用户看到同一句话。
 * 这里不塌：类别就是给用户的事实，判语按类别选、网关原文按 classifier 口径拼。
 */
enum class CompletionOutcome {
    /** 正文在（`content` 非空）。 */
    HasContent,

    /** 只给了思考（`reasoning_content` / `reasoning` 有值、正文空）——上下文或 max_tokens 不够时被截断。 */
    ReasoningOnly,

    /** 正文确实为空且没有思考。 */
    EmptyContent,

    /** 响应里没有 `choices`，或结构不是预期的那个形状（解析失败也算这档）。 */
    NoChoices,
}

/**
 * 网关给出的终止原因（DSH `FinishReasonMap` 口径，人 2026-12-18 裁「接 finish_reason，DSH 对齐」）。
 *
 * 它与 [CompletionOutcome] 是**正交的两轴**——DSH 那边 FinishReason 与 content blocks 也各自独立：
 * 「有正文」与「正文被上限截断」可以同时成立，塌进同一个枚举就说不清这层区别。
 * 这里只归一判语需要的档位；归一化照 DSH 适配器：OpenAI `length`、Anthropic `max_tokens`、
 * Google `MAX_TOKENS` 都归成 `MAX_TOKENS`（`llm-pi-ai/src/stream.ts:117`、`llm-deepseek/src/translate.ts:101`）。
 * 其余值（`stop`/`end_turn`/`STOP`…）归 `STOP`；未知或字段缺席归 null——网关杂值不猜、不硬报错。
 */
enum class CompletionFinishReason {
    /** 正常收尾。 */
    STOP,

    /** 输出撞到 token 上限被截断：这段的结尾不可信。 */
    MAX_TOKENS,
    ;

    companion object {
        /** 各家 wire 值 → 档位；大小写不敏感（Anthropic `stop_reason`、Google `finishReason` 各有形状）。 */
        private val maxTokensWire = setOf("length", "max_tokens", "max_output_tokens")
        private val stopWire = setOf(
            "stop", "end_turn", "stop_sequence", "completed", "finished",
            "tool-calls", "tool_use", "tool_calls", "function_call",
        )

        /** wire 缺席或未知值返回 null——网关杂值不猜（DSH 对未映射值 fail-closed 报错，我方判语侧只需两档）。 */
        fun fromWire(wire: String?): CompletionFinishReason? {
            val key = wire?.trim()?.lowercase() ?: return null
            return when {
                key in maxTokensWire -> MAX_TOKENS
                key in stopWire -> STOP
                else -> null
            }
        }
    }
}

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
     * 正文这一层的结论 + 正文本身（不塌缩，见 [CompletionOutcome]）。
     *
     * 与 [chatCompletionContent] 的分工：后者是「正文有就用、没有就 null」的快路径（老调用点零回归）；
     * 这一条给需要**说清为什么没有**的调用点用（compact / 本地识屏 / 取诗 / 识图探测）。
     *
     * `body` 里带 error/message/detail 时一并取回（[gatewayDetail]）——2xx 但网关塞了错误说明的端点
     * 存在，那种原文比「没有内容」更该进判语。
     */
    fun completion(body: String): ParsedCompletion {
        val choice = runCatching { json.parseToJsonElement(body).jsonObject["choices"] }
            .getOrNull()?.jsonArray?.firstOrNull()?.jsonObject
        val message = choice?.get("message")?.jsonObject
        val finishReason = CompletionFinishReason.fromWire(choice?.get("finish_reason")?.jsonPrimitive?.contentOrNull)
        if (message == null) {
            // 解析失败与「真没有 choices」在用户侧同形（都是「接口没给出这段回复」），
            // 但原文里若有 error/message/detail 就带出去——那是网关自己说的话。
            return ParsedCompletion(
                CompletionOutcome.NoChoices,
                null,
                errorMessage(body),
                finishReason,
            )
        }
        val content = message["content"]?.jsonPrimitive?.contentOrNull
        if (!content.isNullOrBlank()) {
            return ParsedCompletion(CompletionOutcome.HasContent, content, null, finishReason)
        }
        val reasoning = message["reasoning_content"]?.jsonPrimitive?.contentOrNull
            ?: message["reasoning"]?.jsonPrimitive?.contentOrNull
        return ParsedCompletion(
            if (!reasoning.isNullOrBlank()) CompletionOutcome.ReasoningOnly else CompletionOutcome.EmptyContent,
            null,
            errorMessage(body),
            finishReason,
        )
    }

    /**
     * 按协议取正文层的结论（compact 摘要请求协议化后用：非 completions 协议的响应没有
     * `choices`，硬套 [completion] 会把正常协议判成 NoChoices）。
     * 非 completions 协议没有「结构异常」这一档——正文/思考两轴直接分。
     */
    fun completionFor(protocol: ProtocolKind, body: String): ParsedCompletion {
        if (protocol == ProtocolKind.OPENAI_COMPLETIONS) return completion(body)
        val adapter = adapter(protocol)
        val finishReason = adapter.parseFinishReason(body)
        val content = adapter.parseContent(body)
        if (!content.isNullOrBlank()) {
            return ParsedCompletion(CompletionOutcome.HasContent, content, null, finishReason)
        }
        val reasoning = adapter.parseReasoning(body)
        return ParsedCompletion(
            if (!reasoning.isNullOrBlank()) CompletionOutcome.ReasoningOnly else CompletionOutcome.EmptyContent,
            null,
            errorMessage(body),
            finishReason,
        )
    }

    /** 按协议取终止原因（整响应或流式末帧通用）；该协议不披露或未识别值 = null。 */
    fun finishReasonFor(protocol: ProtocolKind, body: String): CompletionFinishReason? =
        adapter(protocol).parseFinishReason(body)

    /**
     * [completion] 的返回：类别 + 正文（仅 HasContent 时非空）+ 网关原文 + 终止原因。
     * [finishReason] 与 [outcome] 正交：`HasContent + MAX_TOKENS` = 半截正文，是真存在形状。
     */
    data class ParsedCompletion(
        val outcome: CompletionOutcome,
        val content: String?,
        val gatewayDetail: String? = null,
        val finishReason: CompletionFinishReason? = null,
    )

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

    // 「只出思考就截断」的判据不在此单列：它已并入 completion() 的 CompletionOutcome.ReasoningOnly
    // （error-passthrough 解析层接回 6eebca1b 丢弃的 chatCompletionOnlyHasReasoning），
    // 判语按类别选；旧函数全仓 0 调用点，删。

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
