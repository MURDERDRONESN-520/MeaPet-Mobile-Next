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
        reuseDeepSeekKey: Boolean = true
    ): List<Tool> {
        // 复用开关（人裁 2026-11-25）：这一格问的是「主 key 是不是 DeepSeek 的、能不能拿来联网」，
        // 一个真/假判断，不是另一把 key。true 时把主 LLM key 交给 DeepSeek provider；
        // false 时给它空 key（isAvailable=false，auto 路由自动跳过、只剩 AnySearch）。
        // 不再做 host 白名单判定——是否可复用由用户显式声明，不靠猜 host。
        val deepSeekKey = if (reuseDeepSeekKey) chatApiKey.trim() else ""
        val resolver = WebProviderResolver(listOf(
            DeepSeekWebProvider(http, apiKeyProvider = { deepSeekKey }),
            AnySearchWebProvider(http, apiKeyProvider = { anySearchKey })
        ))
        val provider = resolver.resolve(selectedId, chatBaseUrl)
        return listOf(WebSearchTool({ provider }), WebFetchTool({ provider }))
    }
}
