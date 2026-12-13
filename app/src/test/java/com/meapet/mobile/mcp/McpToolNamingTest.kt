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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpToolNamingTest {

    @Test
    fun exposesNamespacedAsciiName() {
        assertEquals(
            "mcp_my_server_files_read",
            McpToolNaming.exposeName("My Server", "files/read"),
        )
    }

    @Test
    fun sanitizesSpacesAndSymbols() {
        val name = McpToolNaming.exposeName("天气 服务!", "get:today")
        assertEquals("mcp_tool_get_today", name)
        assertTrue(name.none { it == ' ' || it == ':' || it == '!' })
    }

    @Test
    fun fitsOpenAiNameLimit() {
        val name = McpToolNaming.exposeName("x".repeat(100), "y".repeat(200))
        assertTrue(name.length <= McpToolNaming.MAX_NAME)
        assertTrue(name.matches(Regex("[a-z0-9_-]+")))
    }

    @Test
    fun uniquenessSuffixesCollisions() {
        val used = mutableSetOf("mcp_s_tool")
        val second = McpToolNaming.unique("mcp_s_tool", used)
        assertEquals("mcp_s_tool_2", second)
        used += second
        assertEquals("mcp_s_tool_3", McpToolNaming.unique("mcp_s_tool", used))
    }

    @Test
    fun uniqueNameStillFitsLimit() {
        val long = "x".repeat(64)
        val unique = McpToolNaming.unique(long, setOf(long))
        assertTrue(unique.length <= McpToolNaming.MAX_NAME)
        assertFalse(unique == long)
    }

    @Test
    fun emptySlugGetsFallback() {
        assertEquals("tool", McpToolNaming.slug("文件读取", 32))
        assertEquals("tool", McpToolNaming.slug("   ", 32))
    }
}
