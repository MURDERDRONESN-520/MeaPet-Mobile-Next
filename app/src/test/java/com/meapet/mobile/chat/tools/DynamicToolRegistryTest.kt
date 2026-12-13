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

package com.meapet.mobile.chat.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicToolRegistryTest {

    private fun tool(name: String, hint: String? = null) = object : Tool {
        override val name = name
        override val schema: JsonObject = buildJsonObject {
            put("type", "function")
            putJsonObject("function") { put("name", name) }
        }
        override val hint: String? = hint

        override suspend fun execute(argumentsJson: String): String = ToolEnvelope.ok(name)
    }

    @Test
    fun schemasIncludeDynamicTools() {
        val static = tool("static")
        val dynamic = tool("mcp_a_b")
        var current = listOf<Tool>(dynamic)
        val registry = ToolRegistry(listOf(static), dynamicTools = { current })

        val names = registry.schemas.jsonArray.map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("static", "mcp_a_b"), names)

        // 动态来源变化后，下一轮 schema 跟着变（不用重建 ChatService）
        current = emptyList()
        val after = registry.schemas.jsonArray.map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("static"), after)
    }

    @Test
    fun executesDynamicToolAndRejectsUnknown() = runBlocking {
        val registry = ToolRegistry(
            listOf(tool("static")),
            dynamicTools = { listOf(tool("mcp_a_b")) },
        )
        assertTrue(registry.execute("mcp_a_b", "{}").contains("\"ok\":true"))
        assertTrue(registry.execute("nope", "{}").contains("unknown_tool"))
    }

    @Test
    fun hintCombinesStaticAndDynamic() {
        val registry = ToolRegistry(
            listOf(tool("static", hint = "static hint")),
            dynamicTools = { listOf(tool("mcp_a_b", hint = "mcp hint")) },
        )
        assertEquals("static hint\nmcp hint", registry.hint)
    }

    @Test
    fun duplicateDynamicNameIsSkipped() {
        val registry = ToolRegistry(
            listOf(tool("same")),
            dynamicTools = { listOf(tool("same"), tool("other")) },
        )
        val names = registry.schemas.jsonArray.map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("same", "other"), names)
    }
}
