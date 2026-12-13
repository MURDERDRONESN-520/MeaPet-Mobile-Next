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

/**
 * MCP 工具名 → OpenAI function 名的映射。
 *
 * 模型的工具名限制比 MCP 严：只允许 `[A-Za-z0-9_-]`、最长 64 字符。
 * MCP 工具可能是 `files/read`、中文名、带空格，也可能两台服务器撞同名工具，
 * 所以统一加 `mcp_<serverSlug>_<toolSlug>` 前缀，超长截断 + 哈希尾，重名再加 `_2`。
 *
 * 纯函数，不碰网络与 Android；单测直接钉边界。
 */
object McpToolNaming {

    /** OpenAI 兼容端点的函数名上限。 */
    const val MAX_NAME = 64

    private const val PREFIX = "mcp_"

    /**
     * 生成基础名（未去重）。
     *
     * server/tool 两段各自 slug 后限长，避免一条超长的 MCP 工具名把整名挤爆；
     * 单段上限留够空间给另一段与哈希尾。
     */
    fun exposeName(serverName: String, toolName: String): String {
        val server = slug(serverName, 24)
        val tool = slug(toolName, 32)
        val base = buildString {
            append(PREFIX)
            append(server)
            append('_')
            append(tool)
        }
        return fit(base)
    }

    /**
     * 在 [used] 里为 [base] 找一个不冲突的名字；找到后由调用方负责加进 [used]。
     *
     * 冲突时从 `_2` 开始追加；后缀本身会占用长度，所以重截一次。
     */
    fun unique(base: String, used: Set<String>): String {
        if (base !in used) return base
        var n = 2
        while (true) {
            val suffix = "_$n"
            val candidate = fit(base.take(MAX_NAME - suffix.length) + suffix)
            if (candidate !in used) return candidate
            n++
        }
    }

    /** 只保留 ASCII 字母/数字/下划线/连字符，小写；空串给个兜底段。 */
    fun slug(raw: String, maxLength: Int): String {
        val sb = StringBuilder(raw.length)
        var lastUnderscore = false
        for (c in raw.trim().lowercase()) {
            val keep = c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_'
            if (keep) {
                sb.append(c)
                lastUnderscore = c == '_'
            } else if (!lastUnderscore && sb.isNotEmpty()) {
                sb.append('_')
                lastUnderscore = true
            }
        }
        val cleaned = sb.toString().trim('_', '-').ifBlank { "tool" }
        return if (cleaned.length <= maxLength) cleaned else cleaned.take(maxLength).trimEnd('_', '-')
    }

    /** 超 64 字符：留 57 位 + `_` + 6 位稳定哈希。 */
    private fun fit(name: String): String {
        if (name.length <= MAX_NAME) return name
        val hash = (name.hashCode().toLong() and 0xffffffffL).toString(16).padStart(6, '0').takeLast(6)
        return name.take(MAX_NAME - 7) + "_" + hash
    }
}
