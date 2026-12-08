/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.chat

import com.meapet.mobile.chat.tools.Tool
import com.meapet.mobile.chat.tools.ToolRegistry
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * ec61c8b 拆分第 1 项：工具消息整轮入历史，但不展示给用户。
 */
class ToolMessagesInHistoryTest {

    private val settings = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
        whenever(it.isKnowledgeEnabled()).thenReturn(false)
    }

    private fun response(body: String) = HttpResponse(200, body.encodeToByteArray(), "application/json")

    @Test
    fun `工具轮整轮入历史且显示层过滤 tool 消息`() = runTest {
        val toolCallResponse = response(
            """{"choices":[{"message":{"role":"assistant","content":"我先查一下","tool_calls":[{"id":"call_1","type":"function","function":{"name":"probe","arguments":"{}"}}]}}]}"""
        )
        val finalResponse = response("""{"choices":[{"message":{"role":"assistant","content":"查完了"}}]}""")
        var call = 0
        val engine = FakeHttpClientEngine { if (call++ == 0) toolCallResponse else finalResponse }

        val tool = object : Tool {
            override val name = "probe"
            override val schema = buildJsonObject { put("name", "probe") }
            override suspend fun execute(argumentsJson: String) = "{\"ok\":true}"
        }
        val cm = ConversationManager()
        val svc = ChatService(
            clientProvider = {
                OpenAiCompatibleClient(
                    apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                    text = { res, _ -> "«R$res»" }, engine = engine
                )
            },
            conversationManager = cm, settingsManager = settings,
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            errorText = { res, _ -> "«R$res»" },
            toolRegistry = ToolRegistry(listOf(tool))
        )

        val result = svc.sendMessage(ChatMessage(role = ChatRole.user, content = "查一下"))

        assertTrue(result.isSuccess)
        val history = cm.getMessages()
        assertTrue("历史应含 tool 消息", history.any { it.role == ChatRole.tool })
        assertTrue("历史应含工具轮的 assistant 片段", history.any { it.content == "我先查一下" })
        assertTrue("历史应含最终回复", history.any { it.content == "查完了" })
        val userMsg = history.first { it.isUser && it.content == "查一下" }
        assertEquals("同一轮 turnId 一致", userMsg.id, history.first { it.role == ChatRole.tool }.turnId)

        val display = svc.getDisplayHistory()
        assertFalse("显示层不应含 tool 消息", display.any { it.role == ChatRole.tool })
        assertTrue("显示层仍含用户消息", display.any { it.isUser })

        // 重试按整轮处理：清掉该 turn 的 tool 消息，不留半轮
        call = 10 // 让后续请求都走最终回复分支
        svc.retryMessage(userMsg)
        assertFalse("重试后不应残留旧轮 tool 消息", cm.getMessages().any { it.role == ChatRole.tool })
        assertFalse("重试后不应残留旧轮 assistant 的 toolCalls", cm.getMessages().any { !it.toolCalls.isNullOrEmpty() })
    }

    @Test
    fun `工具轮带正文时触发 onVisibleFragment 回调`() = runTest {
        val toolResponse = response(
            """{"choices":[{"message":{"role":"assistant","content":"正在查","tool_calls":[{"id":"c1","type":"function","function":{"name":"probe","arguments":"{}"}}]}}]}"""
        )
        val finalResponse = response("""{"choices":[{"message":{"role":"assistant","content":"结果"}}]}""")
        var call = 0
        val engine = FakeHttpClientEngine { if (call++ == 0) toolResponse else finalResponse }
        val tool = object : Tool {
            override val name = "probe"
            override val schema = buildJsonObject { put("name", "probe") }
            override suspend fun execute(argumentsJson: String) = "{}"
        }
        val clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine
            )
        }
        val executor = com.meapet.mobile.chat.pipeline.DefaultRequestExecutor(
            assembler = com.meapet.mobile.chat.pipeline.DefaultRequestAssembler(),
            transport = com.meapet.mobile.chat.pipeline.ClientBackedRequestTransport(clientProvider),
            classifier = com.meapet.mobile.chat.pipeline.DefaultResponseClassifier { r, _ -> "«R$r»" },
            observer = com.meapet.mobile.chat.pipeline.DefaultRequestObserver(),
        )
        val loop = com.meapet.mobile.chat.tools.ChatToolLoop(
            executor = executor,
            registry = ToolRegistry(listOf(tool)),
        )
        val fragments = mutableListOf<String>()
        val result = loop.run(
            model = "gpt-4o-mini",
            messages = listOf(com.meapet.mobile.client.model.ApiRequest.textMessage("user", "查")),
            temperature = null, maxTokens = null,
            onVisibleFragment = { fragments += it.content }
        )

        assertEquals("最终回复正确", "结果", result.finalContent)
        assertEquals("工具轮正文被上抛一次", listOf("正在查"), fragments)
    }

    @Test
    fun `两轮请求中assistant的tool_calls与tool按id配对`() = runTest {
        // 首轮工具调用 → 第二轮普通消息。第二轮请求体必须含带 tool_calls 的 assistant，
        // 且 tool_call_id 匹配——否则端点报 400（tool-call-history-pairing）。
        val toolCallResponse = response(
            """{"choices":[{"message":{"role":"assistant","content":"我先查一下","tool_calls":[{"id":"call_1","type":"function","function":{"name":"probe","arguments":"{\"q\":\"x\"}"}}]}}]}"""
        )
        val finalResponse = response("""{"choices":[{"message":{"role":"assistant","content":"查完了"}}]}""")
        var call = 0
        val engine = FakeHttpClientEngine { if (call++ == 0) toolCallResponse else finalResponse }
        val tool = object : Tool {
            override val name = "probe"
            override val schema = buildJsonObject { put("name", "probe") }
            override suspend fun execute(argumentsJson: String) = "{\"ok\":true}"
        }
        val cm = ConversationManager()
        val svc = ChatService(
            clientProvider = {
                OpenAiCompatibleClient(
                    apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                    text = { res, _ -> "«R$res»" }, engine = engine
                )
            },
            conversationManager = cm, settingsManager = settings,
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            errorText = { res, _ -> "«R$res»" },
            toolRegistry = ToolRegistry(listOf(tool))
        )

        assertTrue(svc.sendMessage(ChatMessage(role = ChatRole.user, content = "查一下")).isSuccess)
        assertTrue(svc.sendMessage(ChatMessage(role = ChatRole.user, content = "再来一条")).isSuccess)

        // 第二轮请求（engine.requests[1] 起，工具循环首轮已发多条）里必须出现配对的 assistant tool_calls
        val allBodies = engine.requests.mapNotNull { (it.body as? RequestBody.Json)?.content }
        val bodyWithToolCalls = allBodies.firstOrNull { it.contains("\"tool_calls\"") }
        assertTrue("请求体必须含 assistant 的 tool_calls", bodyWithToolCalls != null)
        assertTrue("请求体必须含配对的 tool_call_id", bodyWithToolCalls!!.contains("\"tool_call_id\":\"call_1\""))
        // argumentsJson 作为 JSON 字符串嵌进请求体，里面的引号会被转义成 \"
        assertTrue(
            "请求体必须含真实 arguments",
            bodyWithToolCalls.contains("""\"q\":\"x\"""") || bodyWithToolCalls.contains("q\\\":\\\"x"),
        )
    }

    @Test
    fun `落库的assistant带真实argumentsJson`() = runTest {
        val toolCallResponse = response(
            """{"choices":[{"message":{"role":"assistant","content":"查","tool_calls":[{"id":"call_x","type":"function","function":{"name":"probe","arguments":"{\"q\":\"test\"}"}}]}}]}"""
        )
        val finalResponse = response("""{"choices":[{"message":{"role":"assistant","content":"完成"}}]}""")
        var call = 0
        val engine = FakeHttpClientEngine { if (call++ == 0) toolCallResponse else finalResponse }
        val tool = object : Tool {
            override val name = "probe"
            override val schema = buildJsonObject { put("name", "probe") }
            override suspend fun execute(argumentsJson: String) = "{}"
        }
        val cm = ConversationManager()
        val svc = ChatService(
            clientProvider = {
                OpenAiCompatibleClient(
                    apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                    text = { res, _ -> "«R$res»" }, engine = engine
                )
            },
            conversationManager = cm, settingsManager = settings,
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            errorText = { res, _ -> "«R$res»" },
            toolRegistry = ToolRegistry(listOf(tool))
        )

        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "查一下"))

        val assistantWithCalls = cm.getMessages().firstOrNull {
            it.role == ChatRole.assistant && !it.toolCalls.isNullOrEmpty()
        }
        assertTrue("落库的 assistant 必须带 toolCalls", assistantWithCalls != null)
        assertEquals("call_x", assistantWithCalls!!.toolCalls!!.first().id)
        assertEquals("probe", assistantWithCalls.toolCalls!!.first().name)
        assertEquals("{\"q\":\"test\"}", assistantWithCalls.toolCalls!!.first().argumentsJson)
    }
}
