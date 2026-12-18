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
import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DeepSeekWebProvider(
    private val http: JsonHttpClient,
    private val apiKeyProvider: () -> String,
    private val retryDelayMs: Long = 800
) : WebProvider {
    override val id = "deepseek"
    override val endpointHost: String = ENDPOINT_HOST

    private val baseUrl: String = BASE_URL

    override fun isAvailable(): Boolean = apiKeyProvider().isNotBlank()

    override suspend fun search(query: String, limit: Int): WebOutcome<List<SearchHit>> {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) return WebOutcome.Failure(WebError.NOT_CONFIGURED)
        val count = limit.coerceIn(1, 50)
        val payload = buildJsonObject {
            put("query", query)
            put("count", count)
            put("need_content", false)
        }
        return http.requestWebData("$baseUrl/search", payload, apiKey, retryDelayMs) { body ->
            if ("error" in body) return@requestWebData null
            (body["results"] as? JsonArray)?.readSearchHits(count) {
                readSearchHit()?.copy(siteName = readString("site_name"), publishedAt = readString("date"))
            }
        }
    }

    override suspend fun fetch(url: String): WebOutcome<FetchedPage> {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) return WebOutcome.Failure(WebError.NOT_CONFIGURED)
        val payload = buildJsonObject { put("url", url) }
        return http.requestWebData(
            "$baseUrl/fetch", payload, apiKey, retryDelayMs,
            errorForStatus = { if (it == 403) WebError.ACCESS_DENIED else webHttpError(it) }
        ) { body ->
            if ("error" in body) null else body.readFetchedPage()
        }
    }

    companion object {
        private const val ENDPOINT_HOST = "api.deepseek.com"
        private const val BASE_URL = "https://$ENDPOINT_HOST/v1/tools"

        fun canReuseChatKey(chatBaseUrl: String): Boolean {
            val uri = try {
                URI(chatBaseUrl.trim())
            } catch (_: URISyntaxException) {
                return false
            }
            return ENDPOINT_HOST.equals(uri.host, ignoreCase = true) &&
                "https".equals(uri.scheme, ignoreCase = true) &&
                uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443)
        }
    }
}
