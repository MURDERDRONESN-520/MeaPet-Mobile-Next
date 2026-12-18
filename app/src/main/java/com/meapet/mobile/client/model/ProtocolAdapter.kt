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

package com.meapet.mobile.client.model

import com.meapet.mobile.chat.tools.ToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

/**
 * 协议声明（Kotlin 类型安全实现，非运行时 JSON——人裁 2026-11-29）。
 *
 * 每个协议一个 object：声明端点路径模板、鉴权头、请求体构造、响应解析、工具格式。
 * canonical 消息格式是 **OpenAI Chat**（JsonObject 列表）——现有 ChatService/ToolLoop
 * 的消息构造零改动；adapter 负责把 canonical 转成目标协议形状。
 *
 * 范围：非流式 + 工具调用。流式/推理字段映射/OAuth 另案。
 */
interface ProtocolAdapter {
    val kind: ProtocolKind

    /** API 根之后的请求路径；model 供路径内含模型的协议（Google）使用。 */
    fun chatPath(model: String): String

    /** 鉴权头（apiKey 空返回空 map，本地模型可用）。 */
    fun authHeaders(apiKey: String): Map<String, String>

    /**
     * 由 canonical 消息 + 工具构造请求体 JSON。
     * @param effort 当前选择镜像的第五键（wire 发送值）；空串=不发送推理字段（off/默认不思考）。
     *   **只读中间层、不碰设置层**——严格"设置→中间层→转换"分层。
     */
    fun buildBody(
        model: String,
        messages: List<JsonObject>,
        temperature: Double?,
        maxTokens: Int?,
        tools: JsonArray?,
        toolChoice: String?,
        effort: String = "",
        compat: com.meapet.mobile.settings.ProviderCompat? = null,
        stream: Boolean = false,
    ): String

    /** 流式请求路径；默认与非流式相同，Google 用 streamGenerateContent。 */
    fun streamPath(model: String): String = chatPath(model)

    /** 该协议的 SSE delta 解码器；null = 不支持流式（transport 回退非流式）。 */
    fun newStreamDecoder(): StreamDecoder? = StreamDecoders.forKind(kind)

    fun parseContent(body: String): String?
    /** 响应里的思考内容（折叠展示用）；无思考返回 null。 */
    fun parseReasoning(body: String): String? = null
    fun parseToolCalls(body: String): List<ToolCall>
    fun parsePromptTokens(body: String): Int?
    fun parseError(body: String): String? = null
    /**
     * 响应披露的终止原因，归一到 [CompletionFinishReason]（DSH FinishReasonMap 口径）。
     * 各家 wire 值见 [CompletionFinishReason.fromWire]；不披露或未识别值返回 null。
     */
    fun parseFinishReason(body: String): CompletionFinishReason? = null
}

/** canonical 消息读取小工具（OpenAI 形状）。 */
private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
private fun JsonObject.obj(key: String): JsonObject? = this[key]?.jsonObject
private fun JsonObject.arr(key: String): JsonArray? = runCatching { this[key]?.jsonArray }.getOrNull()
private fun elemStr(e: JsonElement): String? = runCatching { e.jsonPrimitive.contentOrNull }.getOrNull()
private fun root(body: String): JsonObject? = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

/** pi-ai 默认思考预算：minimal/low/medium/high（xhigh/max 归 high），并留 1024 token 给回答。 */
private const val MIN_ANSWER_TOKENS = 1024
private fun thinkingBudgetForLevel(effort: String, ceiling: Int?): Int? {
    if (effort.isBlank()) return null
    val level = if (effort.equals("xhigh", true) || effort.equals("max", true)) "high" else effort
    val budget = when (level.lowercase()) {
        "minimal" -> 1024
        "low" -> 2048
        "medium" -> 8192
        "high" -> 16384
        else -> return null
    }
    val cap = ceiling ?: return budget
    val clamped = kotlin.math.min(budget, kotlin.math.max(0, cap - MIN_ANSWER_TOKENS))
    return clamped.takeIf { it > 0 }
}

/** 解析 chatTemplateArgs/Kwargs 的 $var 占位（thinking.enabled / thinking.budget）为实际值。 */
private fun resolveTemplate(dict: JsonObject, effort: String, budget: Int?): JsonObject = buildJsonObject {
    dict.forEach { (key, value) ->
        if (value is JsonObject) {
            when (value["\$var"]?.jsonPrimitive?.contentOrNull) {
                "thinking.enabled" -> put(key, effort.isNotBlank())
                "thinking.budget" -> budget?.let { put(key, it) }
                else -> put(key, value)
            }
        } else put(key, value)
    }
}

private fun canonicalTools(tools: JsonArray?): List<Triple<String, String?, JsonElement?>> =
    tools.orEmpty().mapNotNull { t ->
        val f = runCatching { t.jsonObject.obj("function") }.getOrNull() ?: return@mapNotNull null
        val name = f.str("name") ?: return@mapNotNull null
        Triple(name, f.str("description"), f["parameters"])
    }

/** OpenAI Chat Completions——复刻现有 ApiRequest/ApiResponse 行为，保证零回归。 */
object OpenAiCompletionsAdapter : ProtocolAdapter {
    override val kind = ProtocolKind.OPENAI_COMPLETIONS
    override fun chatPath(model: String) = "chat/completions"
    override fun authHeaders(apiKey: String) = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")

    override fun buildBody(model: String, messages: List<JsonObject>, temperature: Double?, maxTokens: Int?,
                           tools: JsonArray?, toolChoice: String?, effort: String,
                           compat: com.meapet.mobile.settings.ProviderCompat?,
                           stream: Boolean,
                           ): String = buildJsonObject {
        put("model", model)
        // DSH/pi-ai: supportsDeveloperRole=false 时 system 提示必须用 `system`（pi-ai 默认会按
        // baseURL 把 reasoning 模型的 system 猜成 `developer`，多数 OpenAI 兼容网关拒收）。
        // 我方 canonical 消息本就是 system；此处显式门禁，保证任何上游改写都不会变 developer。
        put("messages", buildJsonArray { messages.forEach { msg ->
            if (compat?.supportsDeveloperRole == false && msg["role"]?.jsonPrimitive?.contentOrNull == "developer") {
                add(buildJsonObject {
                    put("role", "system")
                    msg["content"]?.let { put("content", it) }
                })
            } else add(msg)
        } })
        temperature?.let { put("temperature", it) }
        // compat.maxTokensField（pi-ai 语义）：默认 max_tokens；显式 max_completion_tokens 时改字段名
        maxTokens?.let { mt ->
            if (compat?.maxTokensField == "max_completion_tokens") put("max_completion_tokens", mt)
            else put("max_tokens", mt)
        }
        put("stream", stream)
        tools?.let { put("tools", it) }
        toolChoice?.let { put("tool_choice", it) }
        // compat.thinkingFormat：全量对齐 pi-ai 的各家"思考开关/强度"字段形状
        // DSH/pi-ai: supportsReasoningEffort=false 时端点不接受 reasoning_effort——
        // 所有 thinkingFormat 分支都不得下发档位字段（仍可下发各家自己的思考开关）。
        val effortAllowed = compat?.supportsReasoningEffort != false
        // on 看原始 effort（用户是否选了思考）——supportsReasoningEffort=false 的端点要用它决定各家开关的 enabled；
        // effectiveEffort 只控制「是否下发档位值」，不支持 effort 的端点恒不下发。
        val on = effort.isNotBlank()
        val effectiveEffort = if (effortAllowed) effort else ""
        val budget = thinkingBudgetForLevel(effectiveEffort, maxTokens)
        // DSH 对齐（reasoning-effort-dsh-align）：off 且端点支持 reasoning_effort 时，整个推理字段不发——
        // DSH `profileOptions` 的 `reasoning === 'off' ? undefined : reasoning`（adapter.ts:152）。
        // 之前 openrouter 分支 off 时仍写 `reasoning:{effort:"none"}`，端点不认该字段 → 400
        // `Unsupported parameter(s): 'reasoning'`（GLM-5.3 实测）。
        // 注意：supportsReasoningEffort=false 的端点要的是各家「开关」（reasoning:{enabled} / thinking:{type}），
        // 这些与档位无关、off 时也必须写（表示关闭），所以只在「支持 effort 且 off」时跳过。
        // 不能用提前 return：后面的 openRouterRouting 与思考无关，不能跳过。
        val skipThinkingFields = effortAllowed && !on
        if (!skipThinkingFields) when (compat?.thinkingFormat) {
            "zai" -> {
                put("thinking", buildJsonObject {
                    put("type", if (on) "enabled" else "disabled")
                    put("clear_thinking", false)
                })
                if (effortAllowed && on) put("reasoning_effort", effort)
            }
            "qwen" -> {
                put("enable_thinking", on)
                if (effortAllowed && on) put("reasoning_effort", effort)
            }
            "qwen-chat-template" -> put("chat_template_kwargs", buildJsonObject {
                put("enable_thinking", on)
                put("preserve_thinking", true)
            })
            "chat-template" -> compat.chatTemplateKwargs?.let { put("chat_template_kwargs", resolveTemplate(it, effectiveEffort, budget)) }
            "baseten" -> {
                compat.chatTemplateArgs?.let { put("chat_template_args", resolveTemplate(it, effectiveEffort, budget)) }
                // supportsReasoningEffort=false：完全不发该字段（不是发 "none"）
                if (effortAllowed) put("reasoning_effort", if (on) effort else "none")
            }
            "deepseek" -> {
                put("thinking", buildJsonObject { put("type", if (on) "enabled" else "disabled") })
                if (effortAllowed && on) put("reasoning_effort", effort)
            }
            "openrouter" -> {
                // 端点支持 reasoning_effort 时优先写它（nvidia 中转实测：写 reasoning 对象→400
                // `Unsupported parameter(s): 'reasoning'`，写 reasoning_effort→200 且思考生效）。
                // 只有端点明确不支持 reasoning_effort 时才写各家的 reasoning 对象开关。
                if (effortAllowed) put("reasoning_effort", effort)
                else put("reasoning", buildJsonObject { put("enabled", on) })
            }
            "together" -> {
                if (effortAllowed) put("reasoning_effort", effort)
                else put("reasoning", buildJsonObject { put("enabled", on) })
            }
            "string-thinking" -> put("thinking", if (on) effectiveEffort else "none")
            else -> if (effortAllowed && on) put("reasoning_effort", effort) // OpenAI 标准
        }
        // thinkingTokenBudgetField：思考与回答共享 max_tokens 时留余量，独立顶层预算字段
        compat?.thinkingTokenBudgetField?.let { field -> budget?.let { put(field, it) } }
        // OpenRouter 路由偏好
        compat?.openRouterRouting?.let { put("provider", it) }
    }.let { json.encodeToString(it) }

    override fun parseContent(body: String) = root(body)?.arr("choices")?.firstOrNull()?.jsonObject
        ?.obj("message")?.str("content")

    override fun parseReasoning(body: String): String? = root(body)?.arr("choices")?.firstOrNull()?.jsonObject
        ?.obj("message")?.let { m -> m.str("reasoning_content") ?: m.str("reasoning") }
        ?.takeIf { it.isNotBlank() }

    override fun parseToolCalls(body: String): List<ToolCall> = root(body)?.arr("choices")?.firstOrNull()?.jsonObject
        ?.obj("message")?.arr("tool_calls").orEmpty().mapNotNull { e ->
            val f = e.jsonObject.obj("function") ?: return@mapNotNull null
            val id = e.jsonObject.str("id") ?: return@mapNotNull null
            val name = f.str("name") ?: return@mapNotNull null
            ToolCall(id, name, f.str("arguments") ?: "{}")
        } ?: emptyList()

    override fun parsePromptTokens(body: String) = root(body)?.obj("usage")?.str("prompt_tokens")?.toIntOrNull()
    override fun parseError(body: String) = root(body)?.obj("error")?.str("message")
    override fun parseFinishReason(body: String) =
        CompletionFinishReason.fromWire(root(body)?.arr("choices")?.firstOrNull()?.jsonObject?.str("finish_reason"))
}

/** Anthropic Messages——一手事实：POST /v1/messages、x-api-key + anthropic-version、system 独立、工具 input_schema。 */
object AnthropicMessagesAdapter : ProtocolAdapter {
    override val kind = ProtocolKind.ANTHROPIC_MESSAGES
    override fun chatPath(model: String) = "messages"
    override fun authHeaders(apiKey: String) = if (apiKey.isBlank()) emptyMap() else mapOf(
        "x-api-key" to apiKey,
        "anthropic-version" to "2023-06-01",
    )

    override fun buildBody(model: String, messages: List<JsonObject>, temperature: Double?, maxTokens: Int?,
                           tools: JsonArray?, toolChoice: String?, effort: String,
                           compat: com.meapet.mobile.settings.ProviderCompat?,
                           stream: Boolean,
                           ): String {
        // system 消息抽到顶层 system；其余转成 Anthropic content blocks
        val systemText = messages.filter { it.str("role") == "system" }.joinToString("\n") { it.str("content") ?: "" }
        val converted = buildJsonArray {
            messages.filter { it.str("role") != "system" }.forEach { m ->
                add(buildJsonObject {
                    val role = when (m.str("role")) {
                        "assistant" -> "assistant"
                        "tool" -> "user" // tool_result 必须包在 user 消息里
                        else -> "user"
                    }
                    put("role", role)
                    val blocks = buildJsonArray {
                        when (m.str("role")) {
                            "tool" -> add(buildJsonObject {
                                put("type", "tool_result")
                                put("tool_use_id", m.str("tool_call_id") ?: "")
                                put("content", m.str("content") ?: "")
                            })
                            "assistant" -> {
                                val tcs = m.arr("tool_calls")
                                if (!tcs.isNullOrEmpty()) tcs.forEach { tc ->
                                    add(buildJsonObject {
                                        put("type", "tool_use")
                                        put("id", tc.jsonObject.str("id") ?: "")
                                        put("name", tc.jsonObject.obj("function")?.str("name") ?: "")
                                        put("input", runCatching {
                                            json.parseToJsonElement(tc.jsonObject.obj("function")?.str("arguments") ?: "{}")
                                        }.getOrElse { buildJsonObject {} })
                                    })
                                } else add(buildJsonObject {
                                    put("type", "text")
                                    put("text", m.str("content") ?: "")
                                })
                            }
                            else -> {
                                // canonical vision: content 是数组 [{type:text/image_url}]
                                val arr = m.arr("content")
                                if (arr != null) arr.forEach { part ->
                                    val p = part.jsonObject
                                    if (p.str("type") == "image_url") add(buildJsonObject {
                                        put("type", "image")
                                        put("source", buildJsonObject {
                                            put("type", "url")
                                            put("url", p.obj("image_url")?.str("url") ?: "")
                                        })
                                    }) else add(buildJsonObject {
                                        put("type", "text")
                                        put("text", p.str("text") ?: "")
                                    })
                                } else add(buildJsonObject {
                                    put("type", "text")
                                    put("text", m.str("content") ?: "")
                                })
                            }
                        }
                    }
                    put("content", blocks)
                })
            }
        }
        return buildJsonObject {
            put("model", model)
            if (stream) put("stream", true) // SSE 增量帧
            put("max_tokens", maxTokens ?: 4096) // Anthropic 必填
            if (systemText.isNotBlank()) put("system", systemText)
            put("messages", converted)
            temperature?.let { put("temperature", it) }
            // effort（wire 发送值）：AMD NIM 的 Anthropic 兼容端实测接受 reasoning_effort；
            // 标准 Anthropic 用 thinking.{type,budget_tokens}——此处取网关实测口径，原厂未实测。
            if (effort.isNotBlank()) put("reasoning_effort", effort)
            val ts = canonicalTools(tools)
            if (ts.isNotEmpty()) put("tools", buildJsonArray {
                ts.forEach { (name, desc, params) ->
                    add(buildJsonObject {
                        put("name", name)
                        desc?.let { put("description", it) }
                        put("input_schema", params ?: buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) })
                    })
                }
            })
        }.let { json.encodeToString(it) }
    }

    override fun parseContent(body: String): String? = root(body)?.arr("content")?.mapNotNull { e ->
        val o = e.jsonObject
        if (o.str("type") == "text") o.str("text") else null
    }?.joinToString("")?.takeIf { it.isNotEmpty() }

    override fun parseReasoning(body: String): String? = root(body)?.arr("content")?.mapNotNull { e ->
        val o = e.jsonObject
        if (o.str("type") != "thinking") return@mapNotNull null
        o.str("thinking") ?: o.arr("thinking")?.mapNotNull { c -> c.jsonObject.str("text") }?.joinToString("")
    }?.joinToString("")?.takeIf { it.isNotBlank() }

    override fun parseToolCalls(body: String): List<ToolCall> = root(body)?.arr("content").orEmpty().mapNotNull { e ->
        val o = e.jsonObject
        if (o.str("type") != "tool_use") return@mapNotNull null
        val id = o.str("id") ?: return@mapNotNull null
        val name = o.str("name") ?: return@mapNotNull null
        ToolCall(id, name, json.encodeToString(o["input"] ?: buildJsonObject {}))
    }

    override fun parsePromptTokens(body: String) = root(body)?.obj("usage")?.str("input_tokens")?.toIntOrNull()
    override fun parseError(body: String) = root(body)?.obj("error")?.str("message")
    override fun parseFinishReason(body: String) = CompletionFinishReason.fromWire(
        root(body)?.str("stop_reason") ?: root(body)?.obj("delta")?.str("stop_reason"),
    )
}

/** Google Generative AI——一手事实：...:generateContent、x-goog-api-key、contents[].parts[]、functionDeclarations。 */
object GoogleGenerativeAiAdapter : ProtocolAdapter {
    override val kind = ProtocolKind.GOOGLE_GENERATIVE_AI

    /** model 含斜杠（如 google/gemma）时保留原样；Google 要求 models/{model}:generateContent。 */
    override fun chatPath(model: String) = "models/$model:generateContent"

    /** Google 流式走 streamGenerateContent + alt=sse（非 body 字段）。 */
    override fun streamPath(model: String) = "models/$model:streamGenerateContent?alt=sse"

    override fun authHeaders(apiKey: String) = if (apiKey.isBlank()) emptyMap() else mapOf("x-goog-api-key" to apiKey)

    override fun buildBody(model: String, messages: List<JsonObject>, temperature: Double?, maxTokens: Int?,
                           tools: JsonArray?, toolChoice: String?, effort: String,
                           compat: com.meapet.mobile.settings.ProviderCompat?,
                           stream: Boolean,
                           ): String {
        val systemText = messages.filter { it.str("role") == "system" }.joinToString("\n") { it.str("content") ?: "" }
        val contents = buildJsonArray {
            messages.filter { it.str("role") != "system" }.forEach { m ->
                add(buildJsonObject {
                    put("role", if (m.str("role") == "assistant" || m.str("role") == "tool") "model" else "user")
                    put("parts", buildJsonArray {
                        when (m.str("role")) {
                            "tool" -> add(buildJsonObject {
                                put("functionResponse", buildJsonObject {
                                    put("name", m.str("name") ?: "")
                                    put("response", buildJsonObject { put("output", m.str("content") ?: "") })
                                })
                            })
                            "assistant" -> {
                                val tcs = m.arr("tool_calls")
                                if (!tcs.isNullOrEmpty()) tcs.forEach { tc ->
                                    add(buildJsonObject {
                                        put("functionCall", buildJsonObject {
                                            put("name", tc.jsonObject.obj("function")?.str("name") ?: "")
                                            put("args", runCatching {
                                                json.parseToJsonElement(tc.jsonObject.obj("function")?.str("arguments") ?: "{}")
                                            }.getOrElse { buildJsonObject {} })
                                        })
                                    })
                                } else add(buildJsonObject { put("text", m.str("content") ?: "") })
                            }
                            else -> {
                                val arr = m.arr("content")
                                if (arr != null) arr.forEach { part ->
                                    val p = part.jsonObject
                                    if (p.str("type") == "image_url") add(buildJsonObject {
                                        put("inlineData", buildJsonObject {
                                            put("mimeType", "image/jpeg")
                                            put("data", p.obj("image_url")?.str("url")?.removePrefix("data:image/jpeg;base64,") ?: "")
                                        })
                                    }) else add(buildJsonObject { put("text", p.str("text") ?: "") })
                                } else add(buildJsonObject { put("text", m.str("content") ?: "") })
                            }
                        }
                    })
                })
            }
        }
        return buildJsonObject {
            put("contents", contents)
            if (systemText.isNotBlank()) put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", systemText) }) })
            })
            val cfg = buildJsonObject {
                temperature?.let { put("temperature", it) }
                maxTokens?.let { put("maxOutputTokens", it) }
                // effort（wire 发送值）：Google 用 thinkingConfig.thinkingLevel（pi-ai 一手语义）
                if (effort.isNotBlank()) put("thinkingConfig", buildJsonObject {
                    put("thinkingLevel", effort)
                    put("includeThoughts", true)
                })
            }
            if (cfg.isNotEmpty()) put("generationConfig", cfg)
            val ts = canonicalTools(tools)
            if (ts.isNotEmpty()) put("tools", buildJsonArray {
                add(buildJsonObject {
                    put("functionDeclarations", buildJsonArray {
                        ts.forEach { (name, desc, params) ->
                            add(buildJsonObject {
                                put("name", name)
                                desc?.let { put("description", it) }
                                put("parameters", params ?: buildJsonObject { put("type", "OBJECT"); put("properties", buildJsonObject {}) })
                            })
                        }
                    })
                })
            })
        }.let { json.encodeToString(it) }
    }

    override fun parseContent(body: String): String? = root(body)?.arr("candidates")?.firstOrNull()?.jsonObject
        ?.obj("content")?.arr("parts")?.mapNotNull { it.jsonObject.str("text") }?.joinToString("")?.takeIf { it.isNotEmpty() }

    override fun parseReasoning(body: String): String? = root(body)?.arr("candidates")?.firstOrNull()?.jsonObject
        ?.obj("content")?.arr("parts")?.mapNotNull { e ->
            val p = e.jsonObject
            if (p["thought"]?.jsonPrimitive?.content?.toBoolean() == true) p.str("text") else null
        }?.joinToString("")?.takeIf { it.isNotBlank() }

    override fun parseToolCalls(body: String): List<ToolCall> = root(body)?.arr("candidates")?.firstOrNull()?.jsonObject
        ?.obj("content")?.arr("parts").orEmpty().mapNotNull { e ->
            val fc = e.jsonObject.obj("functionCall") ?: return@mapNotNull null
            val name = fc.str("name") ?: return@mapNotNull null
            ToolCall("google-${name}-${System.currentTimeMillis()}", name, json.encodeToString(fc["args"] ?: buildJsonObject {}))
        }

    override fun parsePromptTokens(body: String) = root(body)?.obj("usageMetadata")?.str("promptTokenCount")?.toIntOrNull()
    override fun parseError(body: String) = root(body)?.obj("error")?.str("message")
    // Google 的终止原因挂在 candidate 上、值大写（STOP / MAX_TOKENS…）；fromWire 已归小写
    override fun parseFinishReason(body: String) =
        CompletionFinishReason.fromWire(root(body)?.arr("candidates")?.firstOrNull()?.jsonObject?.str("finishReason"))
}

/** OpenAI Responses——过渡语义来自 pi-ai openai-responses-shared.ts + 官方 SDK；官网被 Cloudflare 挡，待官方一手校验。 */
object OpenAiResponsesAdapter : ProtocolAdapter {
    override val kind = ProtocolKind.OPENAI_RESPONSES
    override fun chatPath(model: String) = "responses"
    override fun authHeaders(apiKey: String) = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")

    override fun buildBody(model: String, messages: List<JsonObject>, temperature: Double?, maxTokens: Int?,
                           tools: JsonArray?, toolChoice: String?, effort: String,
                           compat: com.meapet.mobile.settings.ProviderCompat?,
                           stream: Boolean,
                           ): String = buildJsonObject {
        put("model", model)
        if (stream) put("stream", true) // SSE 增量帧
        put("input", buildJsonArray {
            messages.forEach { m ->
                when (m.str("role")) {
                    "tool" -> add(buildJsonObject {
                        put("type", "function_call_output")
                        put("call_id", m.str("tool_call_id") ?: "")
                        put("output", m.str("content") ?: "")
                    })
                    "assistant" -> {
                        val tcs = m.arr("tool_calls")
                        if (!tcs.isNullOrEmpty()) tcs.forEach { tc ->
                            add(buildJsonObject {
                                put("type", "function_call")
                                put("call_id", tc.jsonObject.str("id") ?: "")
                                put("name", tc.jsonObject.obj("function")?.str("name") ?: "")
                                put("arguments", tc.jsonObject.obj("function")?.str("arguments") ?: "{}")
                            })
                        } else add(buildJsonObject { put("role", "assistant"); put("content", m.str("content") ?: "") })
                    }
                    else -> add(buildJsonObject {
                        put("role", m.str("role") ?: "user")
                        put("content", m.str("content") ?: "")
                    })
                }
            }
        })
        temperature?.let { put("temperature", it) }
        maxTokens?.let { put("max_output_tokens", it.coerceAtLeast(16)) } // pi-ai: Responses 拒绝 <16
        if (effort.isNotBlank()) put("reasoning", buildJsonObject { put("effort", effort) })
        val ts = canonicalTools(tools)
        if (ts.isNotEmpty()) put("tools", buildJsonArray {
            ts.forEach { (name, desc, params) ->
                add(buildJsonObject {
                    put("type", "function")
                    put("name", name)
                    desc?.let { put("description", it) }
                    put("parameters", params ?: buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) })
                })
            }
        })
    }.let { json.encodeToString(it) }

    override fun parseContent(body: String): String? = root(body)?.arr("output")?.mapNotNull { e ->
        val o = e.jsonObject
        if (o.str("type") != "message") return@mapNotNull null
        o.arr("content")?.mapNotNull { c -> c.jsonObject.str("text") }?.joinToString("")?.takeIf { it.isNotEmpty() }
    }?.joinToString("")?.takeIf { it.isNotEmpty() }

    override fun parseReasoning(body: String): String? = root(body)?.arr("output")?.mapNotNull { e ->
        val o = e.jsonObject
        if (o.str("type") != "reasoning") return@mapNotNull null
        o.arr("summary")?.mapNotNull { s -> s.jsonObject.str("text") }?.joinToString("")
    }?.joinToString("")?.takeIf { it.isNotBlank() }

    override fun parseToolCalls(body: String): List<ToolCall> = root(body)?.arr("output").orEmpty().mapNotNull { e ->
        val o = e.jsonObject
        if (o.str("type") != "function_call") return@mapNotNull null
        ToolCall(o.str("call_id") ?: "", o.str("name") ?: "", o.str("arguments") ?: "{}")
    }

    override fun parsePromptTokens(body: String) = root(body)?.obj("usage")?.str("input_tokens")?.toIntOrNull()
    override fun parseError(body: String) = root(body)?.obj("error")?.str("message")
    // Responses 非流式：status=incomplete + incomplete_details.reason=max_output_tokens
    override fun parseFinishReason(body: String): CompletionFinishReason? {
        val root = root(body) ?: return null
        if (root.str("status") == "incomplete") {
            val reason = root.obj("incomplete_details")?.str("reason")
            return if (reason == "max_output_tokens") CompletionFinishReason.MAX_TOKENS else null
        }
        return if (root.str("status") == "completed") CompletionFinishReason.STOP else null
    }
}

object ProtocolAdapters {
    fun forKind(kind: ProtocolKind): ProtocolAdapter = when (kind) {
        ProtocolKind.OPENAI_COMPLETIONS -> OpenAiCompletionsAdapter
        ProtocolKind.OPENAI_RESPONSES -> OpenAiResponsesAdapter
        ProtocolKind.ANTHROPIC_MESSAGES -> AnthropicMessagesAdapter
        ProtocolKind.GOOGLE_GENERATIVE_AI -> GoogleGenerativeAiAdapter
    }
}
