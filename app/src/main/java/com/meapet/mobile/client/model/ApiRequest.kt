/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

import com.meapet.mobile.client.MultipartPart
import com.meapet.mobile.client.model.ProtocolAdapters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val json = Json { encodeDefaults = false }

/**
 * OpenAI 兼容 API 请求体构建辅助函数。
 *
 * 仅负责生成 JSON 字符串或多媒体表单部件，不定义任何业务领域数据类。
 * 调用方可将返回值直接传入 [com.meapet.mobile.client.OpenAiCompatibleClient]。
 */
object ApiRequest {

    /**
     * 构建 `/chat/completions` 请求体。
     *
     * @param messages 消息列表，由 [textMessage] 或 [visionMessage] 生成
     */
    fun chatCompletion(
        model: String,
        messages: List<JsonObject>,
        temperature: Double? = null,
        maxTokens: Int? = null,
        stream: Boolean = false,
        /** 可选工具数组；null = 本次请求不带 tools（沿用原有行为）。 */
        tools: JsonArray? = null,
        /** 工具选择策略（如 "auto"）；null = 不显式指定。 */
        toolChoice: String? = null
    ): String = buildJsonObject {
        put("model", model)
        put("messages", buildJsonArray { messages.forEach { add(it) } })
        temperature?.let { put("temperature", it) }
        maxTokens?.let { put("max_tokens", it) }
        put("stream", stream)
        tools?.let { put("tools", it) }
        toolChoice?.let { put("tool_choice", it) }
    }.let { json.encodeToString(it) }

    /**
     * 按协议构造聊天请求体（声明驱动）。canonical 消息为 OpenAI 形状，adapter 转成目标协议。
     * 现有 [chatCompletion] 保留为 openai-completions 快路径，零回归。
     */
    fun chatCompletionFor(
        protocol: ProtocolKind,
        model: String,
        messages: List<JsonObject>,
        temperature: Double? = null,
        maxTokens: Int? = null,
        tools: JsonArray? = null,
        toolChoice: String? = null,
        /** 当前选择镜像第五键的 wire 发送值；空串=不发送推理字段。 */
        effort: String = "",
        /** provider 请求兼容开关（maxTokensField/thinkingFormat 等），null=默认。 */
        compat: com.meapet.mobile.settings.ProviderCompat? = null,
        /** SSE 流式请求；底层产多帧，表层是否逐字上屏另议。 */
        stream: Boolean = false,
    ): String = ProtocolAdapters.forKind(protocol).buildBody(model, messages, temperature, maxTokens, tools, toolChoice, effort, compat, stream)

    /**
     * assistant 的原始工具调用消息（回灌给模型，保留 tool_calls 字段）。
     * [content] 默认空——工具轮常无正文；历史回灌时若 assistant 同时带正文与 calls，
     * 传实际正文让两者共存（正文被压缩/摘要后仍按历史里的现值回灌）。
     */
    fun assistantToolCallsMessage(
        toolCalls: List<com.meapet.mobile.chat.tools.ToolCall>,
        content: String = "",
    ): JsonObject =
        buildJsonObject {
            put("role", "assistant")
            put("content", content)
            put("tool_calls", buildJsonArray {
                toolCalls.forEach { call ->
                    add(buildJsonObject {
                        put("id", call.id)
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", call.name)
                            put("arguments", call.argumentsJson)
                        })
                    })
                }
            })
        }

    /** 工具结果消息：`role=tool` + `tool_call_id` + 结果文本；toolName 供 Google functionResponse 等协议回灌。 */
    fun toolMessage(toolCallId: String, content: String, toolName: String? = null): JsonObject = buildJsonObject {
        put("role", "tool")
        put("tool_call_id", toolCallId)
        put("content", content)
        toolName?.let { put("name", it) }
    }

    /** 纯文本消息。 */
    fun textMessage(role: String, content: String): JsonObject = buildJsonObject {
        put("role", role)
        put("content", content)
    }

    /** 多模态（Vision）消息，content 为 text / image_url 数组。 */
    fun visionMessage(role: String, content: List<JsonObject>): JsonObject = buildJsonObject {
        put("role", role)
        put("content", buildJsonArray { content.forEach { add(it) } })
    }

    /** 文本内容片段。 */
    fun textContent(text: String): JsonObject = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    /** 图片 URL 内容片段。 */
    fun imageUrlContent(url: String, detail: String? = null): JsonObject = buildJsonObject {
        put("type", "image_url")
        put("image_url", buildJsonObject {
            put("url", url)
            detail?.let { put("detail", it) }
        })
    }

    /**
     * 构建 `/audio/transcriptions` 所需的 multipart/form-data 部件列表。
     *
     * @param contentType 音频文件 MIME 类型，例如 `audio/mpeg`、`audio/wav`、`audio/mp4`
     */
    fun transcriptionParts(
        file: ByteArray,
        filename: String,
        model: String,
        language: String? = null,
        prompt: String? = null,
        responseFormat: String? = null,
        temperature: Double? = null,
        contentType: String = "audio/mpeg"
    ): List<MultipartPart> = buildList {
        add(
            MultipartPart(
                name = "file",
                filename = filename,
                contentType = contentType,
                body = file
            )
        )
        add(textPart("model", model))
        language?.let { add(textPart("language", it)) }
        prompt?.let { add(textPart("prompt", it)) }
        responseFormat?.let { add(textPart("response_format", it)) }
        temperature?.let { add(textPart("temperature", it.toString())) }
    }

    /**
     * 构建 `/audio/speech` 请求体。
     */
    fun speech(
        model: String,
        input: String,
        voice: String,
        responseFormat: String? = null,
        speed: Double? = null
    ): String = buildJsonObject {
        put("model", model)
        put("input", input)
        put("voice", voice)
        responseFormat?.let { put("response_format", it) }
        speed?.let { put("speed", it) }
    }.let { json.encodeToString(it) }

    private fun textPart(name: String, value: String): MultipartPart = MultipartPart(
        name = name,
        filename = null,
        contentType = null,
        body = value.encodeToByteArray()
    )
}
