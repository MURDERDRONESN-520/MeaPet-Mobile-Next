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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

class AnySearchWebProvider(
    private val http: JsonHttpClient,
    private val apiKeyProvider: () -> String,
    private val retryDelayMs: Long = 800
) : WebProvider {
    override val id = "anysearch"
    override val endpointHost: String = ENDPOINT_HOST

    private val baseUrl: String = BASE_URL

    override fun isAvailable(): Boolean = true

    override suspend fun search(query: String, limit: Int): WebOutcome<List<SearchHit>> {
        val count = limit.coerceIn(1, 10)
        val payload = buildJsonObject {
            put("query", query)
            put("max_results", count)
        }
        return http.requestWebData("$baseUrl/search", payload, apiKeyProvider().trim(), retryDelayMs) { body ->
            val data = body.successData() ?: return@requestWebData null
            (data["results"] as? JsonArray)?.readSearchHits(count)
        }
    }

    override suspend fun fetch(url: String): WebOutcome<FetchedPage> {
        val payload = buildJsonObject { put("url", url) }
        return http.requestWebData(
            "$baseUrl/extract", payload, apiKeyProvider().trim(), retryDelayMs,
            errorForStatus = { if (it == 422) WebError.NOT_FOUND else webHttpError(it) }
        ) { body ->
            body.successData()?.readFetchedPage()
        }
    }

    private fun JsonObject.successData(): JsonObject? {
        val code = (get("code") as? JsonPrimitive)?.takeUnless { it.isString }
        return if (code?.intOrNull == 0) get("data") as? JsonObject else null
    }

    private companion object {
        const val ENDPOINT_HOST = "api.anysearch.com"
        const val BASE_URL = "https://$ENDPOINT_HOST/v1"
    }
}
