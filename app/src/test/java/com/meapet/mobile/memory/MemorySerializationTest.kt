/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 白喵喵喵喵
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

package com.meapet.mobile.memory

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MemorySerializationTest {

    @Test
    fun roundTripPreservesTrickyContent() {
        val items = listOf(
            MemoryItem(
                id = "id-1",
                content = "用户说: \"}, {\" 是老解析器的分隔符, 还有 []{} 这种",
                type = MemoryType.FACTUAL,
                importance = 0.9f,
                createdAt = 1234567890L,
                lastAccessedAt = 1234567999L,
                accessCount = 3,
                sourceMessageId = "msg-42",
                keywords = listOf("name", "带\"引号\"的关键词")
            ),
            MemoryItem(
                id = "id-2",
                content = "多行内容\n第二行\r\n\t带制表符\\反斜杠 \\uCAFE 也不能被转义吞掉",
                type = MemoryType.LONG_TERM,
                importance = 0.5f
            ),
            MemoryItem(
                id = "id-3",
                content = "emoji 测试 🐱🎉 猫娘喵~ ㊙️",
                type = MemoryType.SHORT_TERM,
                sourceMessageId = null,
                keywords = emptyList()
            )
        )

        val json = MemorySerialization.encode(items)
        val decoded = MemorySerialization.decode(json)

        assertEquals(items, decoded)
    }

    @Test
    fun roundTripEmptyList() {
        val decoded = MemorySerialization.decode(MemorySerialization.encode(emptyList()))
        assertTrue(decoded.isEmpty())
    }

    @Test
    fun decodeMalformedJsonThrows() {
        assertFailsWith<Exception> {
            MemorySerialization.decode("not a json at all }{")
        }
    }

    @Test
    fun decodeIgnoresUnknownKeys() {
        val json = """[{"id":"x","content":"c","type":"CORE_TRAIT","importance":0.8,
            "createdAt":1,"lastAccessedAt":2,"accessCount":5,"sourceMessageId":null,
            "keywords":["a"],"futureField":"ignored"}]"""
        val decoded = MemorySerialization.decode(json)
        assertEquals(1, decoded.size)
        assertEquals(MemoryType.CORE_TRAIT, decoded[0].type)
        assertEquals("c", decoded[0].content)
    }
}
