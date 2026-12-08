/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 * Copyright (c) 2026 白喵喵喵喵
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

package com.meapet.mobile.client

import android.util.Log
import com.meapet.mobile.R
import com.meapet.mobile.client.exception.ApiException
import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.client.model.ProtocolAdapters
import com.meapet.mobile.client.model.ProtocolKind

/**
 * OpenAI 兼容 HTTP 客户端。
 *
 * 特点：
 * - 仅负责 HTTP 通信与请求体序列化，不处理业务逻辑；
 * - 所有 API 返回原始 JSON 字符串或二进制字节数组，由调用方自行解析；
 * - HTTP 引擎通过 [HttpClientEngine] 抽象注入，默认使用 Ktor CIO；
 * - 所有公开方法均为 `suspend`，原生协程支持；
 * - 用户在设置里填的是 **完整 API 根**（含版本路径，如 `/v1`、`/v4`），客户端只补齐后面的请求路径
 *   （`/chat/completions`、`/models` 等），**不会**自动附加任何版本号。
 *
 * 例如填 `https://api.openai.com/v1` → 实际请求 `https://api.openai.com/v1/chat/completions`；
 * 填 `https://open.bigmodel.cn/api/paas/v4` → 实际请求 `https://open.bigmodel.cn/api/paas/v4/chat/completions`。
 *
 * @param apiKey API 密钥
 * @param baseUrl 完整 API 根地址，例如 `https://api.openai.com/v1`
 * @param text 用户可见文案解析（i18n 批 E）：HTTP 错误判语按状态码取资源，
 *   由装配层注入（AppContainer/ViewModel 走 getString，单测给桩）
 * @param engine HTTP 引擎，单元测试可注入 Fake 实现
 */
class OpenAiCompatibleClient(
    private val apiKey: String,
    baseUrl: String,
    private val text: (res: Int, args: Array<out Any?>) -> String,
    private val engine: HttpClientEngine = KtorHttpClientEngine(),
    /** 当前选择协议（中间层第四键）；默认 openai-completions 保证老调用点零回归。 */
    private val protocol: ProtocolKind = ProtocolKind.OPENAI_COMPLETIONS,
) {

    /**
     * 规范化后的 API 根（无尾部 `/`）：
     * - 去空白、去尾部 `/`
     * - 版本路径由用户填写，原样保留
     */
    private val baseUrl: String = normalizeBaseUrl(baseUrl)

    /** `GET .../models`（完整路径为 `{base}/models`） */
    suspend fun listModels(): String {
        val request = HttpRequest(
            method = HttpMethod.GET,
            url = apiUrl("models"),
            headers = authHeaders()
        )
        return executeExpectText(request)
    }

    /**
     * `POST ...` 聊天补全——按当前协议声明选路径与鉴权头。
     * @param model 供路径内含模型的协议（Google）使用；老调用点不传，completions 不用。
     */
    suspend fun chatCompletion(requestBody: String, model: String = ""): String {
        // model 为空 = 内部辅助请求（记忆总结/识图/日记等）——其 body 按 OpenAI 格式写死，
        // 固定走 completions，不受当前 provider 协议影响。主聊天显式传 model → 按协议分派。
        val adapter = ProtocolAdapters.forKind(
            if (model.isBlank()) ProtocolKind.OPENAI_COMPLETIONS else protocol
        )
        val request = HttpRequest(
            method = HttpMethod.POST,
            url = apiUrl(adapter.chatPath(model)),
            headers = adapter.authHeaders(apiKey),
            body = RequestBody.Json(requestBody)
        )
        // 调试：记请求路径 + 思考字段原文（不记 key/messages 正文），核对 model 级 compat 生效
        Log.d(TAG, "chat request path=${request.url} thinking=" + runCatching {
            val o = kotlinx.serialization.json.Json.parseToJsonElement(requestBody)
                as? kotlinx.serialization.json.JsonObject
            o?.let { obj ->
                listOf("thinking", "reasoning_effort", "reasoning", "enable_thinking", "chat_template_kwargs",
                    "chat_template_args", "thinking_token_budget").mapNotNull { k ->
                    obj[k]?.toString()?.let { "$k=$it" }
                }.joinToString(",")
            } ?: "parse-failed"
        }.getOrDefault("parse-failed"))
        return executeExpectText(request)
    }

    /**
     * 流式聊天补全：按协议选 streamPath（Google 用 streamGenerateContent），逐 SSE 事件回调。
     * 非 2xx 不抛 ApiException，直接返回 HttpResponse——由 RequestClassifier 统一分类（错误一等公民）。
     */
    suspend fun chatCompletionStream(
        requestBody: String,
        model: String,
        onEvent: (SseEvent) -> Unit,
    ): HttpResponse {
        val adapter = ProtocolAdapters.forKind(
            if (model.isBlank()) ProtocolKind.OPENAI_COMPLETIONS else protocol
        )
        val request = HttpRequest(
            method = HttpMethod.POST,
            url = apiUrl(adapter.streamPath(model)),
            headers = adapter.authHeaders(apiKey),
            body = RequestBody.Json(requestBody),
        )
        return engine.stream(request, onEvent)
    }

    /** `POST .../audio/transcriptions` */
    suspend fun createTranscription(parts: List<MultipartPart>): String {
        val request = HttpRequest(
            method = HttpMethod.POST,
            url = apiUrl("audio/transcriptions"),
            headers = authHeaders(),
            body = RequestBody.Multipart(parts)
        )
        return executeExpectText(request)
    }

    /** `POST .../audio/speech` */
    suspend fun createSpeech(requestBody: String): ByteArray {
        val request = HttpRequest(
            method = HttpMethod.POST,
            url = apiUrl("audio/speech"),
            headers = authHeaders(),
            body = RequestBody.Json(requestBody)
        )
        return executeExpectOk(request).body
    }

    /**
     * 在 API 根之后补齐请求路径。
     *
     * @param path API 根之后的路径，例如 `"chat/completions"` / `"models"`
     */
    private fun apiUrl(path: String): String {
        val cleaned = path.trim().trimStart('/')
        require(cleaned.isNotEmpty()) { "API path must not be empty" }
        return "$baseUrl/$cleaned"
    }

    companion object {
        private const val TAG = "OpenAiCompatibleClient"

        /**
         * 把用户填写的地址规范成 API 根：去空白、去尾部 `/`，其余原样保留。
         *
         * - `https://api.openai.com/v1/` → `https://api.openai.com/v1`
         * - `https://open.bigmodel.cn/api/paas/v4` → `https://open.bigmodel.cn/api/paas/v4`
         * - `https://proxy.example.com/openai/v1/` → `https://proxy.example.com/openai/v1`
         */
        internal fun normalizeBaseUrl(raw: String): String =
            raw.trim().trimEnd('/')
    }

    /** 关闭底层 HTTP 引擎，释放资源。 */
    fun close() {
        engine.close()
    }

    /**
     * API Key 为空时不带 `Authorization` 头——本地模型（Ollama / LM Studio 等）通常
     * 不需要鉴权，未填 Key 也能工作；云端服务缺 Key 会返回 401，由上层给出友好提示。
     */
    private fun authHeaders(): Map<String, String> =
        if (apiKey.isBlank()) {
            emptyMap()
        } else {
            mapOf("Authorization" to "Bearer $apiKey")
        }

    private suspend fun executeExpectText(request: HttpRequest): String {
        val response = executeExpectOk(request)
        return response.bodyAsText()
    }

    private suspend fun executeExpectOk(request: HttpRequest): HttpResponse {
        val response = engine.execute(request)
        if (response.statusCode !in 200..299) {
            val body = response.bodyAsText()
            // 原始响应体只进日志：排查时必须有它（此前既不进 UI 也不进日志，
            // 用户只看到「请求过于频繁」而无从判断真因），但可能含冗长的网关堆栈
            Log.w(TAG, "HTTP ${response.statusCode} on ${request.url}: $body")
            // 面向用户的友好文案（状态码判语 + 网关给出的具体原因）
            val code = response.statusCode
            val base = text(ApiException.baseMessageRes(code), ApiException.baseMessageArgs(code))
            val shown = ApiException.detailShown(ApiResponse.errorMessage(body))
            throw ApiException(
                statusCode = code,
                responseBody = body,
                message = if (shown == null) base else text(R.string.api_error_detail_fmt, arrayOf(base, shown))
            )
        }
        return response
    }
}
