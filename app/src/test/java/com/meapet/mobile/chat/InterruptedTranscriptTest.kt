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

import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.SseEvent
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * 用户主动打断在途 turn（cancel-interrupted-transcript，人裁 2026-12-05）。
 *
 * 对齐 DSH 取消语义（agent.ts:493-515、agent.ts:454-463）逐条钉：
 * 1) 已收到的半截正文以 `interrupted:true` 入史成为正式气泡，不蒸发；
 * 2) 什么都没收到时不落消息（不伪造历史）；
 * 3) 那句提问不标 failed（user 入史后取消不撤回，照常进后续请求）；
 * 4) 半截气泡进后续请求投影（模型知道自己上次只说到一半）；
 * 5) 非打断的取消（清除/抢占）不落半截、照旧标 failed——维持原口径。
 *
 * 输入全部来自内存 Fake：第一次请求逐帧发出后挂起，由测试打断；不访问网络。
 */
class InterruptedTranscriptTest {

    private companion object {
        val sse = HttpResponse(200, ByteArray(0), "text/event-stream; charset=utf-8")

        fun deltaFrame(text: String) =
            SseEvent("""{"choices":[{"delta":{"content":"$text"},"finish_reason":null}]}""")

        val successFrames = listOf(
            deltaFrame("好的"),
            SseEvent("""{"choices":[{"delta":{},"finish_reason":"stop"}]}"""),
            SseEvent("""{"choices":[],"usage":{"prompt_tokens":5}}"""),
            SseEvent("[DONE]"),
        )
    }

    /** 第一次请求：发完 [firstFrames] 后挂起在 gate，直到被取消；后续请求立即完整回复。 */
    private class HangingEngine(
        private val firstFrames: List<SseEvent>,
        private val gate: CompletableDeferred<Unit>,
        private val framesPublished: CompletableDeferred<Unit>,
    ) : HttpClientEngine {
        var attempts = 0
            private set
        val bodies = mutableListOf<String>()

        override suspend fun execute(request: HttpRequest): HttpResponse =
            error("expected the streaming entry point")

        override suspend fun stream(request: HttpRequest, onEvent: (SseEvent) -> Unit): HttpResponse {
            attempts++
            bodies += (request.body as RequestBody.Json).content
            if (attempts == 1) {
                firstFrames.forEach(onEvent)
                framesPublished.complete(Unit)
                gate.await() // interrupt / 非打断取消时抛 CancellationException
                return sse
            }
            successFrames.forEach(onEvent)
            return sse
        }

        override fun close() = Unit
    }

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

    private fun service(engine: HttpClientEngine) = ChatService(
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

    @Test
    fun `打断在途流式回复时半截正文以interrupted入史且提问不标failed`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val framesPublished = CompletableDeferred<Unit>()
        val engine = HangingEngine(listOf(deltaFrame("前半句"), deltaFrame("后半句")), gate, framesPublished)
        val svc = service(engine)
        var interruptedMsg: ChatMessage? = null
        svc.onInterruptedAssistant = { interruptedMsg = it }

        val user = ChatMessage(role = ChatRole.user, content = "讲一个长故事")
        val send = async { svc.sendMessage(user) }
        framesPublished.await()
        assertNotNull("打断前草稿通道必须有可见半截正文", svc.streamingPreview.value)

        val turnId = svc.interruptActiveTurn()
        assertEquals("打断返回的 turn id 就是本轮 user 消息 id", user.id, turnId)

        val result = send.await()
        assertTrue("被打断的轮以失败（取消）收尾返回", result.isFailure)

        val history = svc.getHistory()
        val half = history.single { it.role == ChatRole.assistant }
        assertTrue("半截回复必须带 interrupted 标记（DSH assistant/message interrupted:true）", half.interrupted)
        assertEquals(user.id, half.turnId)
        assertTrue("入史的必须是已收到的可见前缀", half.content.contains("前半句"))

        val storedUser = history.first { it.id == user.id }
        assertFalse("DSH 口径：user 入史后取消不撤回，打断轮不标 failed", storedUser.failed)
        assertNull("打断消费草稿后预览通道必须清空", svc.streamingPreview.value)
        assertEquals("VM 即时上屏回调收到的是同一条气泡", half.id, interruptedMsg?.id)
    }

    @Test
    fun `没有任何可见正文时打断不伪造半截消息`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val framesPublished = CompletableDeferred<Unit>()
        val engine = HangingEngine(emptyList(), gate, framesPublished)
        val svc = service(engine)
        var interruptedMsg: ChatMessage? = null
        svc.onInterruptedAssistant = { interruptedMsg = it }

        val user = ChatMessage(role = ChatRole.user, content = "第一句")
        val send = async { svc.sendMessage(user) }
        framesPublished.await()

        val turnId = svc.interruptActiveTurn()
        assertEquals(user.id, turnId)
        send.await()

        val history = svc.getHistory()
        assertTrue("什么都没收到时不落任何 assistant（不伪造历史）",
            history.none { it.role == ChatRole.assistant })
        assertFalse("打断轮照旧不标 failed", history.first { it.id == user.id }.failed)
        assertNull(interruptedMsg)
    }

    @Test
    fun `半截interrupted回复进后续请求投影不蒸发`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val framesPublished = CompletableDeferred<Unit>()
        val engine = HangingEngine(listOf(deltaFrame("前半句")), gate, framesPublished)
        val svc = service(engine)

        val user = ChatMessage(role = ChatRole.user, content = "讲一个长故事")
        val send = async { svc.sendMessage(user) }
        framesPublished.await()
        svc.interruptActiveTurn()
        send.await()

        // 第二次请求：请求体必须同时带回那句提问和半截回复（DSH deriveMessages 整轮重建）
        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "下一句"))
        val secondBody = engine.bodies.last()
        assertTrue("提问照常进后续请求", secondBody.contains("讲一个长故事"))
        assertTrue("半截 interrupted 回复照常进后续请求", secondBody.contains("前半句"))
    }

    @Test
    fun `非打断的取消不落半截且照旧标failed`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val framesPublished = CompletableDeferred<Unit>()
        val engine = HangingEngine(listOf(deltaFrame("前半句")), gate, framesPublished)
        val svc = service(engine)
        var interruptedMsg: ChatMessage? = null
        svc.onInterruptedAssistant = { interruptedMsg = it }

        val user = ChatMessage(role = ChatRole.user, content = "会被清除的一句话")
        val send = async { svc.sendMessage(user) }
        framesPublished.await()

        // 清除/抢占口径的取消（cancelActiveTurnAndJoin），不是打断
        svc.cancelActiveTurnAndJoin()
        val result = send.await()
        assertTrue(result.isFailure)

        val history = svc.getHistory()
        assertTrue("非打断取消不落半截 assistant（维持『取消不落库』原口径）",
            history.none { it.role == ChatRole.assistant })
        assertTrue("非打断取消照旧标 failed", history.first { it.id == user.id }.failed)
        assertNull(interruptedMsg)
    }
}
