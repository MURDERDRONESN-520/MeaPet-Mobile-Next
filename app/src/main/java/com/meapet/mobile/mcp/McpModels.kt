/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.mcp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * 一台远程 MCP（Model Context Protocol）服务器的配置。
 *
 * **token 不在这里**：它单独存 `mcp_token_<id>`（凭据类别，默认不随设置包导出）。
 * 这份 JSON 随设置包走，所以只放可公开的定位信息。
 *
 * @param id 稳定标识（落 token 派生键用；新建后不可改）
 * @param name 显示名（同时参与工具名前缀的 slug）
 * @param url Streamable HTTP 端点（`https://.../mcp` 这类）
 * @param enabled 是否在启动/刷新时连接
 * @param authHeader 鉴权头名；空串 = 不发鉴权头。token 非空时才真正发
 */
@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val authHeader: String = "Authorization",
)

/** `tools/list` 返回的一件工具（schema 为 MCP 的 inputSchema，原样转成 OpenAI function parameters）。 */
data class McpToolInfo(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
)

/** `tools/call` 的结果：`isError` 决定信封走 ok 还是 error，正文是 content 数组拼出的文本。 */
data class McpCallResult(
    val isError: Boolean,
    val text: String,
)

/** 一台服务器在本进程里的连接状态。 */
enum class McpPhase {
    /** 配置里停用了，不连接。 */
    DISABLED,

    /** 正在握手/拉工具列表。 */
    CONNECTING,

    /** 已连上并拿到工具。 */
    READY,

    /** 连接或刷新失败，error 里有原因。 */
    ERROR,
}

/** UI 直接渲染的一台服务器状态（含配置快照，配置改了下一轮刷新会换掉）。 */
data class McpServerStatus(
    val config: McpServerConfig,
    val phase: McpPhase,
    val toolCount: Int = 0,
    /** 原始工具名（不含 mcp_ 前缀），供设置页展开看。 */
    val toolNames: List<String> = emptyList(),
    /** 技术原因原文；UI 负责套本地化前缀。null = 无错误。 */
    val error: String? = null,
    /** 是否已存了 token（只显示有/无，不回显明文）。 */
    val hasToken: Boolean = false,
)

/**
 * MCP 管理器的完整快照。
 *
 * `refreshing` 是"正在连"而不是"有服务器连上"——刷新期间旧工具仍可用
 * （工具注册表每轮现取 [McpManager.currentTools]），不会出现空白期。
 */
data class McpState(
    val servers: List<McpServerStatus> = emptyList(),
    val totalTools: Int = 0,
    val refreshing: Boolean = false,
    val lastRefreshAt: Long = 0L,
)


/** MCP 管理器内部用的 Json（宽容未知字段；工具参数解析/结构化结果回退）。 */
internal val McpJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
