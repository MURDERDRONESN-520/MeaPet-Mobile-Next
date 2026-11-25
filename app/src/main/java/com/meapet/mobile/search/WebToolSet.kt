package com.meapet.mobile.search

import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.chat.tools.ToolRegistry

/**
 * 一次会话的联网工具集（外壳）。
 *
 * 形状照 llz：真正的 web_search/web_fetch 实现在 [WebTools.kt]，provider 在 WebProvider*，
 * 这里只把 [WebToolFactory] 造出的两个工具收成 [ToolRegistry] 供 ChatService 下发与执行。
 */
class WebToolSet(tools: List<Tool>) {
    val registry: ToolRegistry = ToolRegistry(tools)
}
