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

import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * 片 6′ 云端视觉分支的发送契约：
 * - 本轮 user 消息按多模态发（`image_url` + 文本），其余历史照旧纯文本；
 * - 图**不进会话历史**——历史里永远只有文本，重开/回放不会把像素翻出来；
 * - 带图请求失败要记账（累计三次熔断转本地）。
 */
class ChatServiceVisionTest {

    private val dataUrl = "data:image/jpeg;base64,AAAA"

    private fun settings() = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
    }

    private fun service(cm: ConversationManager, engine: FakeHttpClientEngine, sm: SettingsManager) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(apiKey = "sk-test", baseUrl = "https://api.example.com/v1", text = { res, _ -> "«R$res»" }, engine = engine)
        },
        conversationManager = cm,
        settingsManager = sm,
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        // 桩解析器（JVM 测试无 Context）：只回资源 id，见 ContextCompactTest.stubErrorText
        errorText = { res, _ -> "«R$res»" },
    )

    private fun okResponse() = HttpResponse(
        statusCode = 200,
        body = """{"choices":[{"message":{"role":"assistant","content":"看到画面了"}}]}""".encodeToByteArray(),
        contentType = "application/json",
    )

    private fun errorResponse() = HttpResponse(
        statusCode = 500,
        body = """{"error":{"message":"boom"}}""".encodeToByteArray(),
        contentType = "application/json",
    )

    @Test
    fun `本轮消息按多模态发出_历史只留文本`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val cm = ConversationManager()
        val svc = service(cm, engine, settings())

        val msg = ChatMessage(role = ChatRole.user, content = "看看屏幕上")
        val result = svc.sendMessage(msg, dataUrl)

        assertTrue("带图发送应成功", result.isSuccess)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("请求体应含 image_url：$body", body.contains("image_url"))
        assertTrue("请求体应含整屏 data URL", body.contains(dataUrl))
        assertTrue("本轮文本应保留", body.contains("看看屏幕上"))

        val history = cm.getMessages().joinToString("\n") { it.content }
        assertFalse("历史里绝不能出现 base64 图：$history", history.contains("base64"))
        assertEquals("历史里该条仍是原文本", "看看屏幕上", cm.getMessages().first { it.id == msg.id }.content)
    }

    @Test
    fun `不带图时请求体不含图片片段`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(ConversationManager(), engine, settings())

        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "普通一句"))

        val body = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("纯文本请求不该带 image_url：$body", body.contains("image_url"))
    }

    @Test
    fun `带图请求失败要记账`() = runTest {
        val engine = FakeHttpClientEngine { errorResponse() }
        val sm = settings()
        wheneverBlocking { sm.incrementScreenVisionFailCount() }.thenReturn(1)
        val svc = service(ConversationManager(), engine, sm)

        val result = svc.sendMessage(ChatMessage(role = ChatRole.user, content = "看看屏幕上"), dataUrl)

        assertTrue(result.isFailure)
        verifyBlocking(sm) { incrementScreenVisionFailCount() }
    }

    @Test
    fun `普通消息失败不记识图失败账`() = runTest {
        val engine = FakeHttpClientEngine { errorResponse() }
        val sm = settings()
        val svc = service(ConversationManager(), engine, sm)

        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "普通一句"))

        org.mockito.kotlin.verifyBlocking(sm, org.mockito.kotlin.never()) { incrementScreenVisionFailCount() }
    }
}
