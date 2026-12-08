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

package com.meapet.mobile.client

import kotlinx.serialization.json.JsonObject

/** Sends JSON and leaves HTTP status handling to the caller. Never logs request or response data. */
class JsonHttpClient(private val engine: HttpClientEngine) {
    suspend fun postJson(
        url: String,
        json: JsonObject,
        headers: Map<String, String> = emptyMap()
    ): HttpResponse = engine.execute(
        HttpRequest(
            method = HttpMethod.POST,
            url = url,
            headers = headers,
            body = RequestBody.Json(json.toString())
        )
    )
}
