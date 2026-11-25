package com.meapet.mobile.search

import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.client.JsonHttpClient

/** Builds a tool pair with immutable connection settings for one turn. */
class WebToolFactory(private val http: JsonHttpClient) {
    fun create(
        selectedId: String,
        chatBaseUrl: String,
        chatApiKey: String,
        anySearchKey: String,
        deepSeekKey: String = ""
    ): List<Tool> {
        // Key 随主 LLM（人裁 2026-11-25）：联网搜索只有 DeepSeek 服务端支持（账单记模型），
        // 开关打开时必然走那条路，故不做 host 白名单判定——chatBaseUrl 不参与 key 决策，
        // 只留给 resolver 做 auto 路由。独立 key 仅在显式配置时才覆盖。
        val resolvedDeepSeekKey = deepSeekKey.trim().ifEmpty { chatApiKey.trim() }
        val resolver = WebProviderResolver(listOf(
            DeepSeekWebProvider(http, apiKeyProvider = { resolvedDeepSeekKey }),
            AnySearchWebProvider(http, apiKeyProvider = { anySearchKey })
        ))
        val provider = resolver.resolve(selectedId, chatBaseUrl)
        return listOf(WebSearchTool({ provider }), WebFetchTool({ provider }))
    }
}
