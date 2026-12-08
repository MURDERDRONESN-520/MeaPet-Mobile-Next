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

package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.client.model.ApiRequest
import com.meapet.mobile.client.model.ProtocolAdapters
import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * RequestAssembler 默认实现（RequestExecutor 小模块 1）。
 *
 * 职责单一：当前选择 + canonical messages + tools → FrozenRequest（不可变冻结快照）。
 * 复用现有 ApiRequest.chatCompletionFor + ProtocolAdapter，不改协议行为。
 */
class DefaultRequestAssembler : RequestAssembler {
    override fun assemble(
        protocol: ProtocolKind,
        model: String,
        provider: String,
        apiKey: String,
        baseUrl: String,
        messages: List<JsonObject>,
        temperature: Double?,
        maxTokens: Int?,
        tools: JsonArray?,
        effort: String,
        compat: com.meapet.mobile.settings.ProviderCompat?,
        stream: Boolean,
    ): FrozenRequest {
        val adapter = ProtocolAdapters.forKind(protocol)
        val body = ApiRequest.chatCompletionFor(
            protocol = protocol,
            model = model,
            messages = messages,
            temperature = temperature,
            maxTokens = maxTokens,
            tools = tools,
            effort = effort,
            compat = compat,
            stream = stream,
        )
        return FrozenRequest(
            adapter = adapter,
            // 冻结完整 URL（assembler 拼 base + path）。
            // mock 可能破坏 Kotlin 非空契约返回 null，容错为空串（ClientBackedTransport 不用 path）。
            path = (baseUrl ?: "").trim().trimEnd('/') + "/" +
                (if (stream) adapter.streamPath(model) else adapter.chatPath(model)).trimStart('/'),
            // mock 可能返回 null，容错为空串（空 key 不发 Authorization 头，由 client 侧处理）
            headers = adapter.authHeaders(apiKey ?: ""),
            body = body,
            model = model,
            provider = provider,
        )
    }
}
