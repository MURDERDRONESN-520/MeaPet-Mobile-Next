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

import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.client.JsonHttpClient
import com.meapet.mobile.config.WebSearchProviderId

/** Builds a tool pair with immutable connection settings for one turn. */
class WebToolFactory(private val http: JsonHttpClient) {
    /**
     * [mode] 是三档滑条的档位（OFF 由装配层挡住、不会走到这里）。
     * DeepSeek 档把主 LLM key 交给 DeepSeek provider（复用，需主模型是 DeepSeek、会花钱）；
     * AnySearch 档匿名（高级项里可选填自己的 key），DeepSeek provider 给空 key 自然不可用。
     */
    fun create(
        mode: WebSearchProviderId,
        chatBaseUrl: String,
        chatApiKey: String,
        anySearchKey: String,
    ): List<Tool> {
        val deepSeekKey = if (mode == WebSearchProviderId.DEEPSEEK) chatApiKey.trim() else ""
        val resolver = WebProviderResolver(listOf(
            DeepSeekWebProvider(http, apiKeyProvider = { deepSeekKey }),
            AnySearchWebProvider(http, apiKeyProvider = { anySearchKey })
        ))
        val provider = resolver.resolve(mode.id, chatBaseUrl)
        return listOf(WebSearchTool({ provider }), WebFetchTool({ provider }))
    }
}
