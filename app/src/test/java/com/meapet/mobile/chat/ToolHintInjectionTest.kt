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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** A 组：工具说明 hint 拼进首条 system（llz 19d2c8b），且字节稳定、无工具路径不变。 */
class ToolHintInjectionTest {

    private fun settings() = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
        whenever(it.isKnowledgeEnabled()).thenReturn(false)
    }

    private fun service(
        sm: SettingsManager,
        registry: ToolRegistry?,
        engine: FakeHttpClientEngine
    ) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine
            )
        },
        conversationManager = ConversationManager(),
        settingsManager = sm,
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = { res, _ -> "«R$res»" },
        toolRegistry = registry
    )

    private fun okResponse() = HttpResponse(
        200,
        """{"choices":[{"message":{"role":"assistant","content":"好的"}}]}""".encodeToByteArray(),
        "application/json"
    )

    private val testHint = "【测试工具】这是工具使用说明。"

    @Test
    fun `有工具注册表时首条 system 含 hint`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val tool = object : Tool {
            override val name = "probe"
            override val schema = buildJsonObject { put("name", "probe") }
            override val hint = testHint
            override suspend fun execute(argumentsJson: String) = "{}"
        }
        val svc = service(settings(), ToolRegistry(listOf(tool)), engine)

        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "你好"))

        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("首条请求应含工具说明", body.contains(testHint.take(20)))
    }

    @Test
    fun `无工具注册表时不注入 hint`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(settings(), null, engine)

        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "你好"))

        val body = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("无工具路径不应含工具说明", body.contains(testHint.take(20)))
    }
}
