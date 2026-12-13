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

class McpServerCodecTest {

    @Test
    fun roundTripKeepsFields() {
        val servers = listOf(
            McpServerConfig("s1", "Files", "https://example.test/mcp", enabled = true, authHeader = "Authorization"),
            McpServerConfig("s2", "Search", "http://10.0.2.2:8765/mcp", enabled = false, authHeader = "X-Api-Key"),
        )
        val decoded = McpServerCodec.decode(McpServerCodec.encode(servers))
        assertEquals(servers, decoded)
    }

    @Test
    fun badJsonIsAnEmptyList() {
        assertTrue(McpServerCodec.decode("{not json").isEmpty())
        assertTrue(McpServerCodec.decode(null).isEmpty())
        assertTrue(McpServerCodec.decode("").isEmpty())
    }

    @Test
    fun rejectsNonHttpUrls() {
        assertFalse(McpServerCodec.isHttpUrl("file:///etc/passwd"))
        assertFalse(McpServerCodec.isHttpUrl("javascript:alert(1)"))
        assertFalse(McpServerCodec.isHttpUrl("https://"))
        assertFalse(McpServerCodec.isHttpUrl("https:///path"))
        assertTrue(McpServerCodec.isHttpUrl("https://example.test/mcp"))
        assertTrue(McpServerCodec.isHttpUrl("http://10.0.2.2:8765/mcp"))
    }

    @Test
    fun sanitizeDropsInvalidAndDeduplicatesIds() {
        val raw = listOf(
            McpServerConfig("ok", "A", "https://a.test/mcp"),
            McpServerConfig("bad id!", "B", "https://b.test/mcp"),
            McpServerConfig("ok", "Duplicate", "https://c.test/mcp"),
            McpServerConfig("ftp", "Ftp", "ftp://d.test/mcp"),
            McpServerConfig("blank", "   ", "https://e.test/mcp"),
        )
        val cleaned = McpServerCodec.sanitize(raw)
        assertEquals(2, cleaned.size)
        assertEquals("ok", cleaned[0].id)
        assertEquals("badid", cleaned[1].id)
    }

    @Test
    fun sanitizeCapsServerCount() {
        val many = (1..(McpServerCodec.MAX_SERVERS + 5)).map {
            McpServerConfig("id$it", "S$it", "https://s$it.test/mcp")
        }
        assertEquals(McpServerCodec.MAX_SERVERS, McpServerCodec.sanitize(many).size)
    }

    @Test
    fun encodeUsesSanitizedList() {
        val encoded = McpServerCodec.encode(
            listOf(McpServerConfig("bad id", "X", "not-a-url"))
        )
        assertEquals("[]", encoded)
    }
}
