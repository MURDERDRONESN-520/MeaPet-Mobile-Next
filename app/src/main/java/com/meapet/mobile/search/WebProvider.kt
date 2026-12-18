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

internal const val DEFAULT_WEB_TIMEOUT_MS = 15_000L

/**
 * 联网服务基础地址：用户填了自定义端点就用它，留空回落官方地址。
 * 去掉尾部斜杠，避免与 `/search`、`/fetch` 拼出双斜杠。
 */
internal fun webBaseUrl(custom: String, fallback: String): String =
    custom.trim().trimEnd('/').ifBlank { fallback }

interface WebProvider {
    val id: String
    val endpointHost: String
    fun isAvailable(): Boolean
    suspend fun search(query: String, limit: Int): WebOutcome<List<SearchHit>>
    suspend fun fetch(url: String): WebOutcome<FetchedPage>
}

sealed interface WebOutcome<out T> {
    data class Ok<T>(val value: T) : WebOutcome<T>
    data class Failure(val error: WebError) : WebOutcome<Nothing>
}

enum class WebError {
    INVALID_REQUEST,
    UNAUTHORIZED,
    QUOTA_EXCEEDED,
    RATE_LIMITED,
    UNAVAILABLE,
    NOT_CONFIGURED,
    NOT_FOUND,
    ACCESS_DENIED
}

data class SearchHit(
    val title: String,
    val url: String,
    val snippet: String,
    val siteName: String? = null,
    val publishedAt: String? = null
)

data class FetchedPage(val title: String, val content: String)
