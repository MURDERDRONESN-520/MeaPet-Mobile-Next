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

package com.meapet.mobile.viewmodel

import com.meapet.mobile.app.AppContainer
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ChatService
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.SseEvent
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.tts.TtsManager
import com.meapet.mobile.update.UpdateChecker
import com.meapet.mobile.update.UpdateCheckResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * 打断入口的 ViewModel 侧（cancel-interrupted-transcript，人裁 2026-12-05）。
 *
 * 用**真实 ChatService + 内存 Fake 引擎**（挂起在途请求）跑通 UI 事件 → 服务 → 状态回写整条链：
 * - 干净中断：乐观提问不标 failed、不弹错误卡、isLoading 复位；
 * - 半截 interrupted 气泡经 VM 接线的 onInterruptedAssistant 即时上屏；
 * - 无在途 turn 时打断是空操作。
 *
 * 服务层语义（半截入史、不伪造、非打断取消照旧标 failed）钉在 InterruptedTranscriptTest。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelInterruptTurnTest {

    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    private lateinit var application: MeaPetApplication
    private lateinit var container: AppContainer
    private lateinit var settingsManager: SettingsManager
    private lateinit var conversationManager: ConversationManager

    private companion object {
        val sse = HttpResponse(200, ByteArray(0), "text/event-stream; charset=utf-8")

        fun deltaFrame(text: String) =
            SseEvent("""{"choices":[{"delta":{"content":"$text"},"finish_reason":null}]}""")
    }

    /** 请求逐帧发出后挂起在 gate，直到被取消。 */
    private class HangingEngine(
        private val frames: List<SseEvent>,
        private val gate: CompletableDeferred<Unit>,
        private val framesPublished: CompletableDeferred<Unit>,
    ) : HttpClientEngine {
        override suspend fun execute(request: HttpRequest): HttpResponse =
            error("expected the streaming entry point")

        override suspend fun stream(request: HttpRequest, onEvent: (SseEvent) -> Unit): HttpResponse {
            frames.forEach(onEvent)
            framesPublished.complete(Unit)
            gate.await()
            return sse
        }

        override fun close() = Unit
    }

    private fun service(engine: HttpClientEngine) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine
            )
        },
        conversationManager = conversationManager,
        settingsManager = settingsManager,
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = { res, _ -> "«R$res»" },
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        application = mock()
        container = mock()
        settingsManager = mock<SettingsManager>().also {
            whenever(it.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
            whenever(it.getModel()).thenReturn("gpt-4o-mini")
            whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
            whenever(it.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
            whenever(it.getReasoningEffort()).thenReturn("")
            whenever(it.getTemperature()).thenReturn(0.8)
            whenever(it.getMaxTokens()).thenReturn(1024)
            whenever(it.isKnowledgeEnabled()).thenReturn(false)
        }
        conversationManager = ConversationManager()
        Mockito.doReturn(mock<UpdateChecker>()).`when`(container).updateChecker
        Mockito.doReturn(mock<TtsManager>()).`when`(container).ttsManager
        Mockito.doReturn(settingsManager).`when`(container).settingsManager
        Mockito.doReturn(conversationManager).`when`(container).conversationManager
        Mockito.doReturn(Job().apply { complete() }).`when`(container).warmUpJob
        whenever(settingsManager.getUpdateCheckUrl()).thenReturn("")
        whenever(settingsManager.getGameState()).thenReturn("")
        wheneverBlocking { settingsManager.setGameState(any()) }.then { }
        Mockito.doReturn(container).`when`(application).container
        Mockito.doAnswer { inv -> "«R${inv.getArgument<Int>(0)}»" }
            .`when`(application).getString(org.mockito.ArgumentMatchers.anyInt())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun ChatViewModel.advance() = dispatcher.scheduler.advanceUntilIdle()

    /**
     * 等在途发送真正收尾。
     *
     * 服务层的取消收尾链条跑在 ChatService 自己的 IO 线程上（dispatcherScope 硬编码
     * Dispatchers.IO，不随测试调度器虚拟化），虚拟时间推进覆盖不到它——
     * 只能有界轮询等回执真正回到 VM 的 fold（最长 2 秒；纯内存 Fake，不存在慢路径）。
     */
    private fun settleSend(vm: ChatViewModel) {
        repeat(400) {
            dispatcher.scheduler.advanceUntilIdle()
            if (!vm.state.value.isLoading) return
            Thread.sleep(5)
        }
        error("在途发送未在 2 秒内收尾")
    }

    /** 等服务的 turn 句柄注册完成（drainInbox 在 IO 线程上先 set 再进请求，这里只兜并发调度）。 */
    private fun awaitTurnActive(svc: ChatService) {
        repeat(400) {
            if (svc.isTurnActive) return
            Thread.sleep(5)
        }
        error("服务未登记在途 turn")
    }

    /**
     * 打断一条在途发送：发送挂起 → InterruptTurn → 发送以取消收尾。
     * 钉三件事（裁决 2026-12-05「干净中断」）：提问不标 failed、error 保持 null、isLoading 复位；
     * 并钉半截气泡已即时上屏（服务经 VM 接线回调追加，不等 reload）。
     */
    @Test
    fun `打断在途发送不标failed不弹错误卡且半截气泡上屏`() = runTest(dispatcher.scheduler) {
        val gate = CompletableDeferred<Unit>()
        val framesPublished = CompletableDeferred<Unit>()
        Mockito.doReturn(service(HangingEngine(listOf(deltaFrame("前半句"), deltaFrame("后半句")), gate, framesPublished)))
            .`when`(container).chatService

        val vm = ChatViewModel(application)
        vm.onEvent(ChatEvent.SendMessage("讲一个长故事"))
        framesPublished.await() // 真实 IO 线程上的请求已发出半截
        vm.advance()
        assertTrue("发送在途时 isLoading", vm.state.value.isLoading)

        vm.onEvent(ChatEvent.InterruptTurn)
        settleSend(vm)

        val state = vm.state.value
        assertFalse("干净中断后 isLoading 必须复位", state.isLoading)
        assertNull("干净中断不弹错误卡（人裁 2026-12-05）", state.error)
        val optimistic = state.messages.first { it.isUser }
        assertFalse("打断轮提问不标 failed（DSH：user 入史后取消不撤回）", optimistic.failed)
        val half = state.messages.single { it.isAssistant }
        assertTrue("半截回复带 interrupted 标记上屏", half.interrupted)
        assertEquals(optimistic.id, half.turnId)
    }

    /**
     * 服务侧落库经 snapshotRevision 广播时，VM 按历史整段重读——
     * 打断轮留下的 [提问, 半截] 必须原样都在、不重复（乐观副本与落库条目是同一个 id）。
     */
    @Test
    fun `打断后的历史重读不重复不丢半截`() = runTest(dispatcher.scheduler) {
        val gate = CompletableDeferred<Unit>()
        val framesPublished = CompletableDeferred<Unit>()
        Mockito.doReturn(service(HangingEngine(listOf(deltaFrame("前半句")), gate, framesPublished)))
            .`when`(container).chatService

        val vm = ChatViewModel(application)
        vm.onEvent(ChatEvent.SendMessage("讲一个长故事"))
        framesPublished.await()
        vm.advance()
        vm.onEvent(ChatEvent.InterruptTurn)
        settleSend(vm)

        conversationManager.replaceAll(conversationManager.getMessages()) // 模拟导入式整体重读
        vm.advance()

        val state = vm.state.value
        assertEquals("提问一条、半截一条", listOf(ChatRole.user, ChatRole.assistant), state.messages.map { it.role })
        assertEquals(1, state.messages.count { it.isAssistant && it.interrupted })
        assertFalse(state.messages.first().failed)
    }

    /** 无在途 turn 时打断是空操作：不动状态。 */
    @Test
    fun `没有在途turn时打断不动状态`() = runTest(dispatcher.scheduler) {
        Mockito.doReturn(service(HangingEngine(emptyList(), CompletableDeferred(), CompletableDeferred())))
            .`when`(container).chatService

        val vm = ChatViewModel(application)
        vm.advance()
        vm.onEvent(ChatEvent.InterruptTurn)
        vm.advance()

        assertFalse(vm.state.value.isLoading)
        assertNull(vm.state.value.error)
        assertTrue(vm.state.value.messages.isEmpty())
    }
}
