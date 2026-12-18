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

package com.meapet.mobile.search

import com.meapet.mobile.client.JsonHttpClient
import com.meapet.mobile.config.WebSearchProtocol
import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * 自定义联网搜索：用户自己的**纯搜索服务**。
 *
 * 协议只决定鉴权与错误约定，不改变搜索语义：
 * - OpenAI 兼容：`Authorization: Bearer <key>`；
 * - Anthropic 兼容：`x-api-key: <key>` + `anthropic-version`。
 *
 * 请求固定为 `POST {base}/search`（`{query, max_results}`）与 `POST {base}/fetch`（`{url}`）；
 * 响应既接受平铺的 `{results:[…]}` / `{title, content}`，也接受 `{code:0,data:{…}}` 包一层。
 * 不走聊天接口，所以不需要模型名。
 */
class CustomWebProvider(
    private val http: JsonHttpClient,
    private val protocolProvider: () -> WebSearchProtocol,
    private val endpointProvider: () -> String,
    private val apiKeyProvider: () -> String,
    private val retryDelayMs: Long = 800
) : WebProvider {
    override val id = "custom"

    private val baseUrl: String get() = webBaseUrl(endpointProvider(), "")

    override val endpointHost: String
        get() = try {
            URI(baseUrl).host.orEmpty()
        } catch (_: URISyntaxException) {
            ""
        }

    override fun isAvailable(): Boolean = baseUrl.isNotBlank()

    override suspend fun search(query: String, limit: Int): WebOutcome<List<SearchHit>> {
        val base = baseUrl
        if (base.isEmpty()) return WebOutcome.Failure(WebError.NOT_CONFIGURED)
        val count = limit.coerceIn(1, 10)
        val payload = buildJsonObject {
            put("query", query)
            put("max_results", count)
        }
        return http.requestWebData(
            "$base/search", payload, apiKey = "", retryDelayMs = retryDelayMs, headers = authHeaders()
        ) { body ->
            val data = body.dataOrSelf() ?: return@requestWebData null
            (data["results"] as? JsonArray)?.readSearchHits(count)
        }
    }

    override suspend fun fetch(url: String): WebOutcome<FetchedPage> {
        val base = baseUrl
        if (base.isEmpty()) return WebOutcome.Failure(WebError.NOT_CONFIGURED)
        val payload = buildJsonObject { put("url", url) }
        val direct = http.requestWebData(
            "$base/fetch",
            payload,
            apiKey = "",
            retryDelayMs = retryDelayMs,
            headers = authHeaders(),
            errorForStatus = ::fetchErrorForStatus
        ) { body ->
            body.dataOrSelf()?.readFetchedPage()
        }
        // 纯搜索服务可能只有批量抽取接口（Tavily 的 /extract），没有 /fetch：
        // 404 时按 {urls:[url]} 再试一次，读 results[0].raw_content。
        if (direct !is WebOutcome.Failure || direct.error != WebError.NOT_FOUND) return direct
        val extractPayload = buildJsonObject {
            put("urls", JsonArray(listOf(JsonPrimitive(url))))
        }
        return http.requestWebData(
            "$base/extract",
            extractPayload,
            apiKey = "",
            retryDelayMs = retryDelayMs,
            headers = authHeaders(),
            errorForStatus = ::fetchErrorForStatus
        ) { body ->
            val data = body.dataOrSelf() ?: return@requestWebData null
            val item = (data["results"] as? JsonArray)?.firstOrNull() as? JsonObject
            val content = item?.readString("raw_content")?.takeIf { it.isNotBlank() }
            if (content == null) null
            else FetchedPage(item.readString("title").orEmpty(), content)
        }
    }

    /** 抓取侧的 403/422 有专门语义：拒访 / 页面没正文。 */
    private fun fetchErrorForStatus(status: Int): WebError = when (status) {
        403 -> WebError.ACCESS_DENIED
        422 -> WebError.NOT_FOUND
        else -> webHttpError(status)
    }

    /** 凭证按协议族放对应头；Key 留空（本地服务）就一个鉴权头都不发。 */
    private fun authHeaders(): Map<String, String> {
        val key = apiKeyProvider().trim()
        return when (protocolProvider()) {
            WebSearchProtocol.OPENAI ->
                if (key.isEmpty()) emptyMap() else mapOf("Authorization" to "Bearer $key")
            WebSearchProtocol.ANTHROPIC -> buildMap {
                if (key.isNotEmpty()) put("x-api-key", key)
                put("anthropic-version", ANTHROPIC_VERSION)
            }
        }
    }

    /**
     * 解 `{code:0,data:{…}}` 信封；没有 `code` 就当响应体本身就是数据。
     * `code` 非 0 视为失败，交给上层报 unavailable。
     */
    private fun JsonObject.dataOrSelf(): JsonObject? {
        val code = (get("code") as? JsonPrimitive)?.takeUnless { it.isString } ?: return this
        return if (code.intOrNull == 0) get("data") as? JsonObject else null
    }

    private companion object {
        const val ANTHROPIC_VERSION = "2023-06-01"
    }
}
