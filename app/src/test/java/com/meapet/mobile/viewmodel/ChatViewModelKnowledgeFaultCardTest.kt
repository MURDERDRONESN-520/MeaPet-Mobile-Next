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

import com.meapet.mobile.R
import com.meapet.mobile.app.AppContainer
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.chat.ChatService
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.knowledge.EventUnit
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeRepository
import com.meapet.mobile.knowledge.KnowledgeRetriever
import com.meapet.mobile.knowledge.RetrievalPolicy
import com.meapet.mobile.knowledge.SemanticPath
import com.meapet.mobile.knowledge.SemanticSearchFault
import com.meapet.mobile.knowledge.SemanticSearchFailure
import com.meapet.mobile.client.model.ProtocolKind
import com.meapet.mobile.settings.SettingsManager
import java.time.LocalDate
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * 语义检索故障那张错误卡的界面形状（error-passthrough A8，人裁 2026-12-18）。
 *
 * 起因：人 2026-12-19 裁「这个不好真机读，需要靠测试钉」——原先挂在「待真机回填」的三条
 * 可观察形状改在这里钉住，不再等装机：
 * ① 错误卡与助手回复气泡**并存**（口径裁「不拦，回复+错误卡并存」），且提问不标 failed；
 * ② 这张卡**不挂** `errorRetryTargetId`——`ChatScreen.kt` 那行
 *   `onRetry.takeIf { state.errorRetryTargetId != null }` 之后只剩 dismiss
 *   （「没有 onRetry 就没有重试按钮」那一半钉在 ErrorBubbleRetrySlotTest）；
 * ③ `/retry` 仍只重发提问那一轮：既不重试检索，也不因故障卡在场而多发或空转。
 *
 * 工装沿用 ChatViewModelInterruptTurnTest：**真 ChatService**（inbox + Dispatchers.IO 那条链是真的）
 * + 内存库 + 一条「在场却断了」的语义路；`settleSend` 有界轮询等 IO 线程收尾（虚拟时间覆盖不到它）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelKnowledgeFaultCardTest {

    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var application: MeaPetApplication
    private lateinit var container: AppContainer
    private lateinit var settingsManager: SettingsManager
    private lateinit var conversationManager: ConversationManager

    private val today = LocalDate.of(2026, 11, 18)

    /**
     * 「能力在场却运行时失败」——A8 判死的那个被吞形状：`available = true`，
     * 每次打分都抛 NETWORK 故障（对应 CloudSweepPath 出网失败）。
     */
    private class AlwaysNetworkFaultPath : SemanticPath {
        override val available = true
        override suspend fun score(
            question: String,
            candidates: List<EventUnit>,
        ): List<RetrievalPolicy.Hit> = throw SemanticSearchFailure(
            SemanticSearchFault(SemanticSearchFault.Kind.NETWORK, detail = "connection reset")
        )
    }

    /** 端点明确回 429 的语义路（sweep-http-status-kind）：判语要说准，且只发一次不撞第二次。 */
    private class Always429FaultPath : SemanticPath {
        var calls = 0
        override val available = true
        override suspend fun score(
            question: String,
            candidates: List<EventUnit>,
        ): List<RetrievalPolicy.Hit> {
            calls++
            throw SemanticSearchFailure(
                SemanticSearchFault(
                    SemanticSearchFault.Kind.NETWORK,
                    detail = "upstream: quota exceeded",
                    status = 429,
                )
            )
        }
    }

    private fun engine() = FakeHttpClientEngine {
        HttpResponse(
            statusCode = 200,
            body = """{"choices":[{"message":{"role":"assistant","content":"收到"}}]}""".encodeToByteArray(),
            contentType = "application/json",
        )
    }

    private suspend fun retriever() = KnowledgeRetriever(
        repository = KnowledgeRepository(tmp.newFolder()).also {
            it.save(
                KnowledgeCard(
                    id = "rec-1", date = "2026-11-02",
                    content = "散文", events = listOf(KnowledgeEvent(id = "e-sea", text = "去了海边")),
                )
            )
        },
        semanticPaths = listOf(AlwaysNetworkFaultPath()),
        today = { today },
    )

    private fun service(engine: FakeHttpClientEngine, r: KnowledgeRetriever) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine
            )
        },
        conversationManager = conversationManager,
        settingsManager = settingsManager,
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        // 带格式参的桩：判语 + 原因要看到 args 才拼得出（与 ChatServiceKnowledgeInjectionTest 同口径）
        errorText = { res, args ->
            if (args.isEmpty()) "«R$res»" else "«R$res»:" + args.joinToString(";")
        },
        knowledgeRetriever = r,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        application = mock()
        container = mock()
        settingsManager = mock<SettingsManager>().also {
            whenever(it.getSystemPrompt(AiLanguage.ZH)).thenReturn("你是梅尔")
            whenever(it.getModel()).thenReturn("gpt-4o-mini")
            whenever(it.getApiUrl()).thenReturn("https://api.example.com/v1")
            whenever(it.getProtocol()).thenReturn(ProtocolKind.OPENAI_COMPLETIONS)
            whenever(it.getReasoningEffort()).thenReturn("")
            whenever(it.getTemperature()).thenReturn(0.8)
            whenever(it.getMaxTokens()).thenReturn(1024)
            whenever(it.isKnowledgeEnabled()).thenReturn(true)
        }
        conversationManager = ConversationManager()
        Mockito.doReturn(mock<com.meapet.mobile.update.UpdateChecker>()).`when`(container).updateChecker
        Mockito.doReturn(mock<com.meapet.mobile.tts.TtsManager>()).`when`(container).ttsManager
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

    /** 同 ChatViewModelInterruptTurnTest：服务层的收尾跑在 ChatService 自己的 IO 线程上，虚拟时间够不着。 */
    private fun settleSend(vm: ChatViewModel) {
        repeat(400) {
            dispatcher.scheduler.advanceUntilIdle()
            if (!vm.state.value.isLoading) return
            Thread.sleep(5)
        }
        error("在途发送未在 2 秒内收尾")
    }

    /** 发一条会被语义路故障命中的消息，返回当时的引擎与 VM。 */
    private suspend fun sentWithFaultCard(): Pair<ChatViewModel, FakeHttpClientEngine> {
        val engine = engine()
        Mockito.doReturn(service(engine, retriever())).`when`(container).chatService
        val vm = ChatViewModel(application)
        vm.advance()
        vm.onEvent(ChatEvent.SendMessage("我们在哪看过雪"))
        settleSend(vm)
        return vm to engine
    }

    private suspend fun sentWith429Card(path: Always429FaultPath): Pair<ChatViewModel, FakeHttpClientEngine> {
        val engine = engine()
        val r = KnowledgeRetriever(
            repository = KnowledgeRepository(tmp.newFolder()).also {
                it.save(
                    KnowledgeCard(
                        id = "rec-1", date = "2026-11-02",
                        content = "散文", events = listOf(KnowledgeEvent(id = "e-sea", text = "去了海边")),
                    )
                )
            },
            semanticPaths = listOf(path),
            today = { today },
        )
        Mockito.doReturn(service(engine, r)).`when`(container).chatService
        val vm = ChatViewModel(application)
        vm.advance()
        vm.onEvent(ChatEvent.SendMessage("我们在哪看过雪"))
        settleSend(vm)
        return vm to engine
    }

    /** ①：不拦发送——回复气泡与错误卡并存，且这条提问不被标 failed。 */
    @Test
    fun `检索断了回复气泡与错误卡并存`() = runTest(dispatcher.scheduler) {
        val (vm, _) = sentWithFaultCard()
        val state = vm.state.value

        assertFalse("发送已收尾", state.isLoading)
        val reply = state.messages.lastOrNull { it.isAssistant }
        assertNotNull("不拦发送：本轮的助手回复气泡必须在", reply)
        assertEquals("收到", reply?.content)
        assertFalse(
            "检索断了不是发送失败，提问不许标 failed",
            state.messages.first { it.isUser }.failed,
        )

        val error = state.error
        assertNotNull("故障必须落到现成的错误卡（ChatUiState.error，正常消息报错那条通路）", error)
        assertTrue(
            "卡上是断线判语 + 原因: $error",
            error!!.contains("«R${R.string.knowledge_search_failed_network}»") &&
                error.contains("connection reset"),
        )
    }

    /** sweep-http-status-kind（人裁 2026-12-19）：端点回 429 时判语说准，且检索只打一次。 */
    @Test
    fun `限流故障卡的判语说准且检索只打一次`() = runTest(dispatcher.scheduler) {
        val path = Always429FaultPath()
        val (vm, _) = sentWith429Card(path)
        val state = vm.state.value

        val error = state.error
        assertNotNull("故障必须落到错误卡", error)
        assertTrue(
            "429 判语必须说准（api_error_429），不得笼统说出网失败: $error",
            error!!.contains("«R${R.string.api_error_429}»") &&
                !error.contains("«R${R.string.knowledge_search_failed_network}»"),
        )
        assertTrue("原因行仍要带网关原文: $error", error.contains("quota exceeded"))
        assertEquals("429 是明确拒绝，检索只打一次、绝不撞第二次", 1, path.calls)
        assertNotNull("不拦发送：本轮助手回复仍在", state.messages.lastOrNull { it.isAssistant })
    }

    /** ②（VM 侧那一半）：这张卡不挂 errorRetryTargetId——界面那行 takeIf 之后只剩 dismiss。 */
    @Test
    fun `检索故障卡不挂重试目标`() = runTest(dispatcher.scheduler) {
        val (vm, _) = sentWithFaultCard()

        assertNotNull("先确认卡在场", vm.state.value.error)
        assertNull(
            "检索故障卡不许挂 errorRetryTargetId（重试按钮只属于发送失败那一轮）",
            vm.state.value.errorRetryTargetId,
        )
    }

    /** ③a：卡在场时 `RetryLastMessage`（错误卡那一路）是空操作——不重发、不清卡、不动历史。 */
    @Test
    fun `检索故障卡在场时RetryLastMessage不重发任何东西`() = runTest(dispatcher.scheduler) {
        val (vm, engine) = sentWithFaultCard()
        val requestsBefore = engine.requests.size
        val historyBefore = conversationManager.getMessages().size

        vm.onEvent(ChatEvent.RetryLastMessage)
        vm.advance()

        assertEquals(
            "没有 errorRetryTargetId 时这一路必须空操作，不许多发一次请求: ${engine.requests.map(HttpRequest::url)}",
            requestsBefore, engine.requests.size,
        )
        assertEquals("也不许改写会话历史", historyBefore, conversationManager.getMessages().size)
        assertFalse("不许把 isLoading 拉起来", vm.state.value.isLoading)
        assertNotNull("空操作不清卡", vm.state.value.error)
    }

    /** ③b：`/retry` 重发的仍是那句提问；检索在重试轮照跑、照断、照样上报。 */
    @Test
    fun `检索故障后斜杠retry重发的仍是提问那一轮`() = runTest(dispatcher.scheduler) {
        val (vm, engine) = sentWithFaultCard()
        val question = vm.state.value.messages.first { it.isUser }.content

        vm.onEvent(ChatEvent.SendMessage("/retry"))
        settleSend(vm)

        assertEquals("第二次请求就是重发那句提问", 2, engine.requests.size)
        val body = (engine.requests[1].body as RequestBody.Json).content
        assertTrue("重发的请求体里必须有那句提问: $body", body.contains(question))
        assertEquals("不许把同一句提问并列成两条", 1, vm.state.value.messages.count { it.isUser })
        assertEquals("重试轮只有一条回复", 1, vm.state.value.messages.count { it.isAssistant })
        assertNotNull("重试轮的检索照跑、照断、照样上卡", vm.state.value.error)
    }
}
