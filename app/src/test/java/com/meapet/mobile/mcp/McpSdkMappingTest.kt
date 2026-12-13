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

import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.EmbeddedResource
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.ResourceLink
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import io.modelcontextprotocol.kotlin.sdk.types.Tool as SdkTool
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 官方 SDK 类型 → 本仓工具面类型的映射。
 *
 * 只测边界（schema 字段、content 各分支），不在 JVM 里造真实 MCP 服务器——
 * 传输层由 SDK 自己测，我们只钉「交进模型的那份东西」。
 */
class McpSdkMappingTest {

    @Test
    fun sdkToolMapsToOurInfo() {
        val sdkTool = SdkTool(
            name = "echo",
            description = "Echo text.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("text") { put("type", "string") }
                },
                required = listOf("text"),
            ),
        )
        val info = sdkTool.toMcpToolInfo()
        assertTrue(info.name == "echo")
        assertTrue(info.description == "Echo text.")
        assertTrue(info.inputSchema["type"]!!.jsonPrimitive.content == "object")
        assertTrue(info.inputSchema["required"] != null)
        assertTrue(info.inputSchema.toString().contains("text"))
    }

    @Test
    fun missingDescriptionBecomesEmpty() {
        val sdkTool = SdkTool(
            name = "x",
            inputSchema = ToolSchema(),
        )
        assertTrue(sdkTool.toMcpToolInfo().description.isEmpty())
        assertTrue(sdkTool.toMcpToolInfo().inputSchema.toString().contains("properties"))
    }

    @Test
    fun textAndMediaContentMap() {
        val result = CallToolResult(
            content = listOf(
                TextContent(text = "hello"),
                ImageContent(data = "AAA", mimeType = "image/png"),
            ),
        )
        val mapped = result.toMcpCallResult()
        assertTrue(!mapped.isError)
        assertTrue(mapped.text.contains("hello"))
        assertTrue(mapped.text.contains("[图片 image/png]"))
    }

    @Test
    fun resourceContentMaps() {
        val result = CallToolResult(
            content = listOf(
                EmbeddedResource(
                    resource = TextResourceContents(text = "body", uri = "file://x")
                ),
                ResourceLink(name = "r", uri = "file://y"),
            ),
        )
        val mapped = result.toMcpCallResult()
        assertTrue(mapped.text.contains("body"))
        assertTrue(mapped.text.contains("file://y"))
    }

    @Test
    fun isErrorIsPassedThrough() {
        val result = CallToolResult(
            content = listOf(TextContent(text = "denied")),
            isError = true,
        )
        assertTrue(result.toMcpCallResult().isError)
    }

    @Test
    fun emptyContentFallsBackToStructuredContent() {
        val result = CallToolResult(
            content = emptyList(),
            structuredContent = buildJsonObject { put("ok", true) },
        )
        assertTrue(result.toMcpCallResult().text.contains("ok"))
    }
}
