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

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test

class McpToolWrapperTest {

    private val info = McpToolInfo(
        name = "echo",
        description = "Echo text.",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        },
    )

    @Test
    fun schemaUsesNamespacedNameAndPassesInputSchema() {
        val tool = buildMcpTool("mcp_s_echo", "S", info) { _, _ -> McpCallResult(false, "") }
        assertTrue(tool.name == "mcp_s_echo")
        val fn = tool.schema["function"]!!.jsonObject
        assertTrue(fn["name"]!!.jsonPrimitive.content == "mcp_s_echo")
        assertTrue(fn["description"]!!.jsonPrimitive.content.contains("[S]"))
        assertTrue(tool.schema["type"]!!.jsonPrimitive.content == "function")
    }

    @Test
    fun successfulCallWrapsOkEnvelope() = runBlocking {
        val tool = buildMcpTool("mcp_s_echo", "S", info) { name, args ->
            assertTrue(name == "echo")
            assertTrue(args["text"]!!.jsonPrimitive.content == "hi")
            McpCallResult(false, "echo: hi")
        }
        val result = tool.execute("""{"text":"hi"}""")
        assertTrue(result.contains("\"ok\":true"))
        assertTrue(result.contains("echo: hi"))
    }

    @Test
    fun errorResultWrapsErrorEnvelope() = runBlocking {
        val tool = buildMcpTool("mcp_s_echo", "S", info) { _, _ ->
            McpCallResult(true, "denied")
        }
        val result = tool.execute("{}")
        assertTrue(result.contains("\"ok\":false"))
        assertTrue(result.contains("mcp_tool_error"))
        assertTrue(result.contains("denied"))
    }

    @Test
    fun badArgumentsDoNotCallServer() = runBlocking {
        var called = false
        val tool = buildMcpTool("mcp_s_echo", "S", info) { _, _ ->
            called = true
            McpCallResult(false, "")
        }
        val result = tool.execute("not json")
        assertTrue(result.contains("mcp_bad_arguments"))
        assertTrue(!called)
    }

    @Test
    fun thrownCallBecomesErrorEnvelope() = runBlocking {
        val tool = buildMcpTool("mcp_s_echo", "S", info) { _, _ ->
            throw IllegalStateException("socket closed")
        }
        val result = tool.execute("{}")
        assertTrue(result.contains("mcp_call_failed"))
        assertTrue(result.contains("socket closed"))
    }

    @Test
    fun longResultIsTruncated() = runBlocking {
        val tool = buildMcpTool("mcp_s_echo", "S", info) { _, _ ->
            McpCallResult(false, "x".repeat(30_000))
        }
        val result = tool.execute("{}")
        assertTrue(result.length < 30_000)
        assertTrue(result.contains("已截断"))
    }

    @Test
    fun argumentsAreParsedAsObject() = runBlocking {
        var seen: JsonObject? = null
        val tool = buildMcpTool("mcp_s_echo", "S", info) { _, args ->
            seen = args
            McpCallResult(false, "ok")
        }
        tool.execute("""{"a":1,"b":"two"}""")
        assertTrue(seen?.get("a")?.jsonPrimitive?.content == "1")
        assertTrue(seen?.get("b")?.jsonPrimitive?.content == "two")
    }
}
