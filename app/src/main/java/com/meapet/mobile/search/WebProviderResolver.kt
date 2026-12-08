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

import java.net.URI
import java.net.URISyntaxException

class WebProviderResolver(private val providers: List<WebProvider>) {
    fun resolve(selectedId: String, chatBaseUrl: String): WebProvider? {
        if (selectedId != "auto") {
            return providers.firstOrNull { it.id == selectedId && it.isAvailable() }
        }
        val host = try {
            URI(chatBaseUrl.trim()).host
        } catch (_: URISyntaxException) {
            null
        }
        val available = providers.filter { it.isAvailable() }
        if (available.isEmpty()) return null
        val (matching, remaining) = available.partition { it.endpointHost.equals(host, ignoreCase = true) }
        return AutoWebProvider(matching + remaining)
    }
}
