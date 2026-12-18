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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal suspend fun <T : Any> JsonHttpClient.requestWebData(
    endpoint: String,
    payload: JsonObject,
    apiKey: String,
    retryDelayMs: Long,
    headers: Map<String, String> = emptyMap(),
    errorForStatus: (Int) -> WebError = ::webHttpError,
    decode: (JsonObject) -> T?
): WebOutcome<T> = try {
    val requestHeaders = buildMap {
        if (apiKey.isNotEmpty()) put("Authorization", "Bearer $apiKey")
        putAll(headers)
    }
    var response = postJson(endpoint, payload, requestHeaders)
    if (response.statusCode == 429 || response.statusCode in 500..599) {
        delay(retryDelayMs)
        response = postJson(endpoint, payload, requestHeaders)
    }
    if (response.statusCode !in 200..299) {
        // Quota errors may contain credentials. Never decode or expose an error body.
        WebOutcome.Failure(errorForStatus(response.statusCode))
    } else {
        val data = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject
        val result = data?.let(decode)
        if (result == null) WebOutcome.Failure(WebError.UNAVAILABLE) else WebOutcome.Ok(result)
    }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    WebOutcome.Failure(WebError.UNAVAILABLE)
}

internal fun webHttpError(status: Int): WebError = when (status) {
    400, 413, 415, 422 -> WebError.INVALID_REQUEST
    401, 403 -> WebError.UNAUTHORIZED
    402 -> WebError.QUOTA_EXCEEDED
    404 -> WebError.NOT_FOUND
    429 -> WebError.RATE_LIMITED
    else -> WebError.UNAVAILABLE
}

internal fun JsonObject.readString(key: String): String? = (get(key) as? JsonPrimitive)
    ?.takeIf { it.isString }?.content

internal fun JsonObject.readFetchedPage(): FetchedPage? {
    val content = readString("content") ?: return null
    return FetchedPage(readString("title").orEmpty(), content)
}

internal fun JsonObject.readSearchHit(): SearchHit? {
    val url = readString("url")?.takeUnless { it.isBlank() } ?: return null
    // 有的搜索服务把摘要叫 snippet，有的（如 Tavily）叫 content。
    val snippet = readString("snippet") ?: readString("content").orEmpty()
    return SearchHit(readString("title").orEmpty(), url, snippet)
}

internal fun JsonArray.readSearchHits(
    limit: Int,
    decode: JsonObject.() -> SearchHit? = JsonObject::readSearchHit
): List<SearchHit> = asSequence().filterIsInstance<JsonObject>().mapNotNull(decode).take(limit).toList()
