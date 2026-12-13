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

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * MCP 服务器列表的 JSON 编解码 + 消毒。
 *
 * 配置存在 DataStore 的一个字符串键里（`mcp_servers`），随设置包导出。
 * 读侧对坏 JSON/旧字段宽容（返回空表/忽略未知键），写侧统一消毒：
 * - id 只允许 `[A-Za-z0-9_-]`（它要拼进凭据派生键）；
 * - URL 必须是 http(s)；
 * - 最多 [MAX_SERVERS] 台，id 去重。
 *
 * 这些规则是纯函数，JVM 单测直接钉。
 */
object McpServerCodec {

    /** 上限：设置页是手填列表，几十台已经超出"手机上一屏能管"的范围。 */
    const val MAX_SERVERS = 20

    /** 名称/URL 的存储长度上限（防一条脏配置把 DataStore 撑大）。 */
    private const val MAX_NAME = 48
    private const val MAX_URL = 2048
    private const val MAX_HEADER = 64

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val listSerializer = ListSerializer(McpServerConfig.serializer())

    fun encode(servers: List<McpServerConfig>): String =
        json.encodeToString(listSerializer, sanitize(servers))

    /** 坏 JSON 一律按"没配过"处理——不能让一条脏值把聊天工具面整体打挂。 */
    fun decode(raw: String?): List<McpServerConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            sanitize(json.decodeFromString(listSerializer, raw))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun sanitize(servers: List<McpServerConfig>): List<McpServerConfig> =
        servers.asSequence()
            .mapNotNull { server ->
                val id = server.id.trim().filter(::isIdChar).take(MAX_NAME)
                val name = server.name.trim().take(MAX_NAME)
                val url = server.url.trim().take(MAX_URL)
                if (id.isBlank() || name.isBlank() || !isHttpUrl(url)) return@mapNotNull null
                McpServerConfig(
                    id = id,
                    name = name,
                    url = url,
                    enabled = server.enabled,
                    authHeader = server.authHeader.trim().take(MAX_HEADER),
                )
            }
            .distinctBy { it.id }
            .take(MAX_SERVERS)
            .toList()

    /** 只认 http/https；`file:`、`javascript:` 之类不允许进网络层。 */
    fun isHttpUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val rest = lower.substringAfter("://")
        return rest.isNotBlank() && !rest.startsWith("/")
    }

    private fun isIdChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_'
}
