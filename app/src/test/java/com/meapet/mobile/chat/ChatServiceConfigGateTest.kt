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

import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** HTTP0 前置校验：URL 或模型名未填时不发请求、不入史，直接返回明确错误。 */
class ChatServiceConfigGateTest {

    private fun settings(url: String, model: String) = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getApiUrl()).thenReturn(url)
        whenever(it.getModel()).thenReturn(model)
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
        whenever(it.isKnowledgeEnabled()).thenReturn(false)
    }

    private fun newService(url: String, model: String, cm: ConversationManager, engine: FakeHttpClientEngine) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient("sk-test", "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine)
        },
        conversationManager = cm,
        settingsManager = settings(url, model),
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = { res, _ -> "«R$res»" },
    )

    @Test
    fun `URL空_不发请求不入史`() = runTest {
        val engine = FakeHttpClientEngine { HttpResponse(200, """{"choices":[]}""".encodeToByteArray(), "application/json") }
        val cm = ConversationManager()
        val result = newService("", "m", cm, engine).sendMessage(ChatMessage(role = ChatRole.user, content = "你好"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.startsWith("«R") == true) // 明确配置错误文案
        assertEquals(0, cm.getMessages().size) // 未入史
        assertEquals(0, engine.requests.size)  // 未发请求
    }

    @Test
    fun `模型空_不发请求不入史`() = runTest {
        val engine = FakeHttpClientEngine { HttpResponse(200, """{"choices":[]}""".encodeToByteArray(), "application/json") }
        val cm = ConversationManager()
        val result = newService("https://api.example.com/v1", "", cm, engine).sendMessage(ChatMessage(role = ChatRole.user, content = "你好"))
        assertTrue(result.isFailure)
        assertEquals(0, cm.getMessages().size)
        assertEquals(0, engine.requests.size)
    }
}
