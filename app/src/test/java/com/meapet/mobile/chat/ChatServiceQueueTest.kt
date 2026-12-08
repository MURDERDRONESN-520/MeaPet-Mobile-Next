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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** inbox 真排队的行为验收：连发不取消在途、FIFO 执行；clear 丢弃排队项。 */
class ChatServiceQueueTest {

    private fun settings() = mock<SettingsManager>().also {
        whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(it.getModel()).thenReturn("m")
        whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(it.getReasoningEffort()).thenReturn("")
        whenever(it.getTemperature()).thenReturn(0.8)
        whenever(it.getMaxTokens()).thenReturn(1024)
        whenever(it.isKnowledgeEnabled()).thenReturn(false)
    }

    private fun service(engine: FakeHttpClientEngine) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine
            )
        },
        conversationManager = ConversationManager(),
        settingsManager = settings(),
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = { res, _ -> "«R$res»" },
    )

    private fun reply(content: String) = HttpResponse(
        200,
        """{"choices":[{"message":{"role":"assistant","content":"$content"}}]}""".encodeToByteArray(),
        "application/json",
    )

    @Test
    fun `连发两条都执行且按FIFO顺序`() = runTest {
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var calls = 0
        val engine = FakeHttpClientEngine { req ->
            val body = (req.body as RequestBody.Json).content
            calls++
            if (calls == 1) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            reply("回复$calls")
        }
        val svc = service(engine)

        val first = launch { svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第一句")) }
        firstStarted.await()
        val second = launch { svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第二句")) }
        kotlinx.coroutines.delay(50) // 让第二条入队
        releaseFirst.complete(Unit)
        val r1 = first.join()
        val r2 = second.join()

        assertEquals(2, calls) // 第二轮未被取消/丢弃
        val bodies = engine.requests.map { (it.body as RequestBody.Json).content }
        assertTrue(bodies[0].contains("第一句"))
        assertTrue(bodies[1].contains("第二句"))
    }

    @Test
    fun `clear丢弃排队中未认领的消息`() = runTest {
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var calls = 0
        val engine = FakeHttpClientEngine {
            calls++
            if (calls == 1) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            reply("回复$calls")
        }
        val svc = service(engine)

        val first = launch { svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第一句")) }
        firstStarted.await()
        var secondResult: Result<*>? = null
        val second = launch {
            secondResult = svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第二句"))
        }
        kotlinx.coroutines.delay(50)
        svc.clearHistory()
        releaseFirst.complete(Unit)
        first.join()
        second.join()

        assertEquals(1, calls) // 第二句没发出
        assertTrue("排队被丢弃时等待方拿到终态而非永久挂起", secondResult?.isFailure == true)
    }
}
