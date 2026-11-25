package com.meapet.mobile.viewmodel

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ChatService
import com.meapet.mobile.chat.ChatUndo
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.app.AppContainer
import com.meapet.mobile.core.UNDO_WINDOW_MS
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryManager
import com.meapet.mobile.memory.MemoryStats
import com.meapet.mobile.memory.MemoryType
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.tts.TtsManager
import com.meapet.mobile.update.UpdateCheckResult
import com.meapet.mobile.update.UpdateChecker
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * [ChatViewModel] 交互测试。
 *
 * 通过 mockStatic 注入 `MeaPetApplication.from` → 假 [AppContainer]，验证
 * UI 事件 → 服务调用 → 状态更新的分发链路。测试协程与 ViewModel 共享
 * [dispatcher]（Main dispatcher），用 `advance()` 推进。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    private lateinit var application: MeaPetApplication
    private lateinit var container: AppContainer
    private lateinit var chatService: ChatService
    private lateinit var conversationManager: ConversationManager
    private lateinit var memoryManager: MemoryManager
    private lateinit var updateChecker: UpdateChecker
    private lateinit var ttsManager: TtsManager
    private lateinit var settingsManager: SettingsManager

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        application = mock()
        container = mock()
        chatService = mock()
        // 分层之后 VM 读的是 getDisplayHistory()（屏幕）与 getContextHistory()（/context 估算），
        // 本文件的用例关心的是 VM 自己的逻辑，不关心屏幕该从哪条下标起——
        // 所以这两个口子一律转发给既有的 getHistory() 桩。
        // 用 thenAnswer 而不是 thenReturn：每个用例各自 whenever(getHistory()) 的桩要能透过来。
        whenever(chatService.getDisplayHistory()).thenAnswer { chatService.getHistory() }
        whenever(chatService.getContextHistory()).thenAnswer { chatService.getHistory() }
        // VM 订阅它的替换代号（导入整体换会话时 UI 要重读）；给真实例，测试里可直接驱动
        conversationManager = ConversationManager()
        memoryManager = mock()
        updateChecker = mock()
        ttsManager = mock()
        settingsManager = mock()
        // AppContainer 属性为 by lazy，whenever(getter) 会拿到 null；用 doReturn 直接设定
        Mockito.doReturn(chatService).`when`(container).chatService
        Mockito.doReturn(conversationManager).`when`(container).conversationManager
        Mockito.doReturn(memoryManager).`when`(container).memoryManager
        Mockito.doReturn(updateChecker).`when`(container).updateChecker
        Mockito.doReturn(ttsManager).`when`(container).ttsManager
        Mockito.doReturn(settingsManager).`when`(container).settingsManager
        Mockito.doReturn(Job().apply { complete() }).`when`(container).warmUpJob
        // 地址一格现在是用户自填的：默认桩给空串 = 不检查，
        // 于是这条 check 桩在多数用例里根本不会被消费（这正是新默认值的语义：出厂不指向任何人）。
        whenever(settingsManager.getUpdateCheckUrl()).thenReturn("")
        whenever(settingsManager.getGameState()).thenReturn("")
        wheneverBlocking { settingsManager.setGameState(anyOrNull()) }.then { }
        wheneverBlocking { updateChecker.check(any()) }.thenReturn(UpdateCheckResult.UpToDate("1.0.0"))
        wheneverBlocking { memoryManager.getStats() }.thenReturn(MemoryStats())
        wheneverBlocking { memoryManager.getAllMemories() }.thenReturn(emptyList())

        // from(application) 真实执行：application 是 MeaPetApplication 的 mock，container 经 doReturn 注入
        Mockito.doReturn(container).`when`(application).container
        // VM 的用户可见文案经 Application.getString 取资源；mock 上给「分支→资源」桩，
        // 让回执仍带上参数（如 /compact 的副本文件名），断言不用认真文案。
        Mockito.doAnswer { inv -> "«R${inv.getArgument<Int>(0)}»" }
            .`when`(application).getString(org.mockito.ArgumentMatchers.anyInt())
        Mockito.doAnswer { inv ->
            val rest = inv.arguments.drop(1).filterNotNull()
            "«R${inv.getArgument<Int>(0)}»" + if (rest.isEmpty()) "" else ":" + rest.joinToString(":")
        }.`when`(application).getString(org.mockito.ArgumentMatchers.anyInt(), any())
        Mockito.doAnswer { inv ->
            val rest = inv.arguments.drop(1).filterNotNull()
            "«R${inv.getArgument<Int>(0)}»" + if (rest.isEmpty()) "" else ":" + rest.joinToString(":")
        }.`when`(application).getString(org.mockito.ArgumentMatchers.anyInt(), any(), any())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** 推进 ViewModel 的主线程协程（共享 scheduler）。 */
    private fun ChatViewModel.advance() {
        dispatcher.scheduler.advanceUntilIdle()
    }

    private fun reply(user: ChatMessage): ChatMessage =
        ChatMessage(role = ChatRole.assistant, content = "收到")

    @Test
    fun `初始化时加载已有会话历史`() = runTest(dispatcher.scheduler) {
        val msg = ChatMessage(role = ChatRole.user, content = "你好")
        whenever(chatService.getHistory()).thenReturn(listOf(msg))

        val vm = ChatViewModel(application)
        vm.advance()

        assertEquals(listOf(msg), vm.state.value.messages)
    }

    /**
     * 上滑翻更早的归档历史。
     *
     * 钉三件事：月份**从新到旧**取、翻到头要把 hasMoreHistory 落下来（否则列表顶部
     * 一直挂着触发钩子连环空跑）、以及归档原文只进屏幕——
     * 它回到模型视野的唯一途径是日记与笔记，而且都不是直接回流。
     */
    @Test
    fun `上滑翻页按轮次取页，翻到底再触发也不重读盘`() = runTest(dispatcher.scheduler) {
        val current = ChatMessage(role = ChatRole.user, content = "本月")
        whenever(chatService.getHistory()).thenReturn(listOf(current))
        whenever(chatService.archivedMonths()).thenReturn(
            listOf(java.time.YearMonth.of(2026, 9), java.time.YearMonth.of(2026, 11))
        )
        // 池子由旧到新，一共 4 条：够不上"至少 50 条且两轮"的下限，
        // 于是第一页就该把整池翻光并收掉钩子——这正是按片翻做不到的（一片只有两条时会卡住）
        val pool = listOf(
            ChatMessage(role = ChatRole.user, content = "九月问"),
            ChatMessage(role = ChatRole.assistant, content = "九月答"),
            ChatMessage(role = ChatRole.user, content = "十一月问"),
            ChatMessage(role = ChatRole.assistant, content = "十一月答"),
        )
        wheneverBlocking { chatService.loadOlderPool() }.thenReturn(pool)

        val vm = ChatViewModel(application)
        vm.advance()
        assertTrue("有归档片就该挂着翻页", vm.state.value.hasMoreHistory)

        vm.loadOlderHistory(); vm.advance()
        assertEquals("拼出来必须是时间正序，倒着翻也不该把列表排乱",
            pool.map { it.content }, vm.state.value.olderMessages.map { it.content })
        assertFalse("翻到底就该停", vm.state.value.hasMoreHistory)
        verifyBlocking(chatService, Mockito.times(1)) { loadOlderPool() }

        // 旧实现拿"待翻月份空了"同时表达"还没读盘"和"真翻完了"，翻完再滑一下就把已翻出的
        // 月份重新排回来。现在两态分开：池子空是终态，不会再碰盘。
        vm.loadOlderHistory(); vm.advance()
        assertEquals(pool.map { it.content }, vm.state.value.olderMessages.map { it.content })
        verifyBlocking(chatService, Mockito.times(1)) { loadOlderPool() }

        assertEquals("归档只进 olderMessages，不混进当前会话段", listOf(current), vm.state.value.messages)
    }

    /**
     * 导入落地走的是 ConversationManager.replaceAll——那是 VM 看不见的外部改动。
     * 不跟着重读，设置页导完回到聊天页看到的还是导入前那份旧副本（真机实测到的缺陷）。
     */
    @Test
    fun `整体替换会话后 UI 换成新历史而不是留着旧副本`() = runTest(dispatcher.scheduler) {
        val stale = ChatMessage(role = ChatRole.user, content = "导入前的旧对话")
        whenever(chatService.getHistory()).thenReturn(listOf(stale))
        val vm = ChatViewModel(application)
        vm.advance()
        assertEquals(listOf(stale), vm.state.value.messages)

        val imported = ChatMessage(role = ChatRole.user, content = "包里的对话")
        whenever(chatService.getHistory()).thenReturn(listOf(imported))
        conversationManager.replaceAll(listOf(imported))
        vm.advance()

        assertEquals(listOf(imported), vm.state.value.messages)
    }

    @Test
    fun `发送消息会调用 ChatService`() = runTest(dispatcher.scheduler) {
        // ViewModel 传入自己的乐观消息（同 id 入史），因此 stub/verify 的是 ChatMessage 重载
        wheneverBlocking { chatService.sendMessage(any<ChatMessage>(), anyOrNull()) }
            .thenReturn(Result.success(ChatMessage(ChatRole.user, "hi") to reply(ChatMessage(ChatRole.user, "hi"))))

        val vm = ChatViewModel(application)
        vm.onEvent(ChatEvent.SendMessage("hi"))
        vm.advance()

        verify(chatService).sendMessage(argThat<ChatMessage> { content == "hi" && role == ChatRole.user }, anyOrNull())
    }

    @Test
    fun `清空会话调用服务并清空消息`() = runTest(dispatcher.scheduler) {
        whenever(chatService.snapshotForClear()).thenReturn(
            com.meapet.mobile.chat.ChatService.ClearSnapshot(
                listOf(ChatMessage(role = ChatRole.user, content = "旧消息")), null
            )
        )
        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.ClearConversation)
        vm.advance()

        verify(chatService).clearHistory()
        assertTrue(vm.state.value.messages.isEmpty())
    }

    @Test
    fun `reloadHistory 丢弃服务侧已不再返回的旧消息避免拼到末尾`() = runTest(dispatcher.scheduler) {
        // 服务侧返回的比 UI 内存里的少，这件事现在有两个来路：归档切走了旧段、多选删除撤掉了旧条。
        // 原先那个来路（上下文预算把旧消息裁掉）已经随分层改造消失了——预算不再有权删历史。
        // 模拟长对话：当前 UI 内存里已有 6 条（5 条旧 + 1 条最新）
        val old1 = ChatMessage(role = ChatRole.user, content = "旧1")
        val old2 = ChatMessage(role = ChatRole.assistant, content = "旧2")
        val old3 = ChatMessage(role = ChatRole.user, content = "旧3")
        val old4 = ChatMessage(role = ChatRole.assistant, content = "旧4")
        val latestUser = ChatMessage(role = ChatRole.user, content = "最新")
        val latestReply = ChatMessage(role = ChatRole.assistant, content = "回复")

        // 启动时加载全量
        whenever(chatService.getHistory()).thenReturn(
            listOf(old1, old2, old3, old4, latestUser, latestReply)
        )
        val vm = ChatViewModel(application)
        vm.advance()

        // 归档/删除之后服务只剩最近的 4 条（old3/old4 起）
        whenever(chatService.getHistory()).thenReturn(
            listOf(old3, old4, latestUser, latestReply)
        )

        vm.reloadHistory()

        // 服务侧已经没有的 old1/old2 不该被拼回末尾；结果 = 新历史（有序）+ 无多余尾巴
        assertEquals(
            listOf(old3, old4, latestUser, latestReply),
            vm.state.value.messages
        )
    }

    @Test
    fun `reloadHistory 保留历史之后新追加的尾部消息`() = runTest(dispatcher.scheduler) {
        // 历史：msg1/msg2 已落库；当前 UI 里在它们之后有一条未落库的系统气泡
        val msg1 = ChatMessage(role = ChatRole.user, content = "a")
        val msg2 = ChatMessage(role = ChatRole.assistant, content = "b")
        val bubble = ChatMessage(role = ChatRole.system, content = "触摸提示")
        whenever(chatService.getHistory()).thenReturn(listOf(msg1, msg2))
        val vm = ChatViewModel(application)
        vm.advance()

        // 构造 current = [msg1, msg2, bubble]（模拟触摸气泡 append 到末尾）
        val current = listOf(msg1, msg2, bubble)

        // merge：history 尾部 msg2 之后的新消息（bubble）应保留，旧历史以 history 为准
        val merged = vm.mergeWithHistory(listOf(msg1, msg2), current)
        assertEquals(listOf(msg1, msg2, bubble), merged)
    }

    @Test
    fun `有用户消息时重试调用服务`() = runTest(dispatcher.scheduler) {
        val user = ChatMessage(role = ChatRole.user, content = "hi")
        whenever(chatService.getHistory()).thenReturn(listOf(user))
        wheneverBlocking { chatService.retryMessage(any<ChatMessage>()) }
            .thenReturn(Result.success(user to reply(user)))

        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.RetryLastMessage)
        vm.advance()

        verify(chatService).retryMessage(argThat<ChatMessage> { id == user.id })
    }

    /**
     * 重试必须重发**界面上那条**消息。
     *
     * 失败的那句现在留在历史里（标 failed，2026-11-05 改的口径），但"往回猜一条 user"
     * 仍然是错的：列表里可能夹着更早的成功消息，猜中它就把它重发一遍，并因为原副本还在
     * UI 里而造出同一个 id 的两份 → LazyColumn 重复 key → 整个应用崩溃。
     */
    @Test
    fun `失败后重试传的是界面最后一条用户消息且不产生重复 id`() = runTest(dispatcher.scheduler) {
        val oldUser = ChatMessage(role = ChatRole.user, content = "老消息")
        val oldReply = ChatMessage(role = ChatRole.assistant, content = "老回复")
        whenever(chatService.getHistory()).thenReturn(listOf(oldUser, oldReply))
        val vm = ChatViewModel(application)
        vm.advance()

        wheneverBlocking { chatService.sendMessage(any<ChatMessage>(), anyOrNull()) }
            .thenReturn(Result.failure(RuntimeException("请求过于频繁")))
        vm.onEvent(ChatEvent.SendMessage("新消息"))
        vm.advance()

        val newUser = vm.state.value.messages.last { it.isUser }
        assertEquals("新消息", newUser.content)

        wheneverBlocking { chatService.retryMessage(any<ChatMessage>()) }
            .thenReturn(Result.success(newUser to ChatMessage(ChatRole.assistant, "新回复")))
        vm.onEvent(ChatEvent.RetryLastMessage)
        vm.advance()

        verify(chatService).retryMessage(argThat<ChatMessage> { id == newUser.id })

        val ids = vm.state.value.messages.map { it.id }
        assertEquals(
            "消息列表存在重复 id: " + vm.state.value.messages.map { it.content },
            ids.size,
            ids.distinct().size
        )
        assertEquals(1, vm.state.value.messages.count { it.content == "老消息" })
    }

    @Test
    fun `打开记忆对话框拉取列表与统计`() = runTest(dispatcher.scheduler) {
        wheneverBlocking { memoryManager.getAllMemories() }
            .thenReturn(listOf(mock<MemoryItem>()))

        val vm = ChatViewModel(application)
        vm.onEvent(ChatEvent.ShowMemories)
        vm.advance()

        val dialog = vm.state.value.memoryDialog
        assertNotNull(dialog)
        assertEquals(1, dialog?.memories?.size)
    }

    /**
     * 发送失败后的消息重复（偶发 bug 的确定性复现）。
     *
     * 失败时 [ChatService.sendMessage] 不回滚，历史里残留一条与 ViewModel 乐观消息
     * 同内容、不同 id 的"幽灵消息"。此后任意一次 `ON_RESUME`（息屏亮屏 / 切后台 /
     * 悬浮窗返回）触发 [ChatViewModel.reloadHistory]，`mergeWithHistory` 因分界消息
     * 不在 UI 列表里（`idxInCurrent == -1`）落入 `takeLast(5)` 兜底分支，乐观消息
     * 因 id 不在历史里被当作"新追加"保留 → 同一句话并列成两条。
     */
    @Test
    fun `发送失败后 resume 不应把同一条消息并列成两条`() = runTest(dispatcher.scheduler) {
        whenever(chatService.getHistory()).thenReturn(emptyList())
        val vm = ChatViewModel(application)
        vm.advance()

        wheneverBlocking { chatService.sendMessage(any<ChatMessage>(), anyOrNull()) }
            .thenReturn(Result.failure(RuntimeException("请求过于频繁")))
        vm.onEvent(ChatEvent.SendMessage("hello"))
        vm.advance()
        assertEquals(1, vm.state.value.messages.count { it.isUser })

        // 真实 ChatService 的副作用：失败但历史里留下了幽灵消息（id 与乐观消息不同）。
        // 时间戳取与乐观消息相同的值——这是最严苛的情形（服务端副本只比它晚几微秒），
        // 合并时必须靠「严格晚于历史末条」把它判成旧副本而丢弃。
        val optimisticTs = vm.state.value.messages.first { it.isUser }.timestamp
        whenever(chatService.getHistory()).thenReturn(
            listOf(ChatMessage(role = ChatRole.user, content = "hello", timestamp = optimisticTs))
        )

        vm.reloadHistory()

        assertEquals(
            "resume 后同一条消息被并列成两条: " + vm.state.value.messages.map { it.content },
            1,
            vm.state.value.messages.count { it.isUser }
        )
    }

    @Test
    fun `无用户消息时重试不调用服务`() = runTest(dispatcher.scheduler) {
        val vm = ChatViewModel(application)

        vm.onEvent(ChatEvent.RetryLastMessage)
        vm.advance()

        org.mockito.kotlin.verify(chatService, org.mockito.kotlin.never())
            .retryMessage(any<ChatMessage>())
    }

    /**
     * 地址改成用户自填（空 = 不检查）之后，"没填就不发请求"这条要有机器判据。
     *
     * 上一版是出厂硬编码指向上游作者的仓库——静默跳过与真的检查过，从外部看不出来；
     * 现在默认不指向任何人，这一格必须钉得住，否则"改成了自填"只是句口头承诺。
     */
    @Test
    fun `没填更新检查地址时启动不发请求`() = runTest(dispatcher.scheduler) {
        whenever(settingsManager.isAutoUpdateCheckEnabled()).thenReturn(true)
        whenever(settingsManager.getUpdateCheckUrl()).thenReturn("")

        ChatViewModel(application).advance()

        verify(updateChecker, never()).check(any())
    }

    @Test
    fun `撤回一条提问会把它引发的回复一起撤掉`() = runTest(dispatcher.scheduler) {
        val q1 = ChatMessage(role = ChatRole.user, content = "第一问")
        val a1 = ChatMessage(role = ChatRole.assistant, content = "第一答")
        val q2 = ChatMessage(role = ChatRole.user, content = "第二问")
        whenever(chatService.getHistory()).thenReturn(listOf(q1, a1, q2))

        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.RecallMessage(q1.id))
        vm.advance()

        verify(chatService).recall(argThat<Set<String>> { this == setOf(q1.id, a1.id) })
        assertEquals(
            "撤回后界面只该剩下第二问: " + vm.state.value.messages.map { it.content },
            listOf("第二问"), vm.state.value.messages.map { it.content }
        )
    }

    @Test
    fun `批量撤回把选中的都撤掉`() = runTest(dispatcher.scheduler) {
        val m1 = ChatMessage(role = ChatRole.user, content = "一")
        val m2 = ChatMessage(role = ChatRole.assistant, content = "二")
        whenever(chatService.getHistory()).thenReturn(listOf(m1, m2))

        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.RecallMessages(listOf(m1.id, m2.id)))
        vm.advance()

        assertTrue("界面应清空", vm.state.value.messages.isEmpty())
    }

    /**
     * 修改只改文本：不截断后面的对话、不再发一次请求。
     *
     * 旧口径"修改并重发"会把这条之后的整段丢掉——用户 2026-11-05 明确否掉：
     * 改文本的动机是"这句写错了"，不是"再问一遍"。
     */
    @Test
    fun `修改只替换文本不重发也不截断`() = runTest(dispatcher.scheduler) {
        val q = ChatMessage(role = ChatRole.user, content = "原文")
        val a = ChatMessage(role = ChatRole.assistant, content = "旧答复")
        val later = ChatMessage(role = ChatRole.user, content = "后来聊的")
        whenever(chatService.getHistory()).thenReturn(listOf(q, a, later))
        whenever(chatService.replaceContent(q.id, "改后的话")).thenReturn(true)

        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.EditMessage(q.id, "改后的话"))
        vm.advance()

        verify(chatService).replaceContent(q.id, "改后的话")
        verify(chatService, never()).removeAfter(any())
        verify(chatService, never()).retryMessage(any<ChatMessage>())
        assertEquals(
            "后面的对话必须原样留着: " + vm.state.value.messages.map { it.content },
            listOf("改后的话", "旧答复", "后来聊的"), vm.state.value.messages.map { it.content }
        )
    }

    @Test
    fun `改回复也走同一条路`() = runTest(dispatcher.scheduler) {
        val q = ChatMessage(role = ChatRole.user, content = "提问")
        val a = ChatMessage(role = ChatRole.assistant, content = "模型说错了")
        whenever(chatService.getHistory()).thenReturn(listOf(q, a))
        whenever(chatService.replaceContent(a.id, "改成对的")).thenReturn(true)

        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.EditMessage(a.id, "改成对的"))
        vm.advance()

        assertEquals("改成对的", vm.state.value.messages.last().content)
    }

    /**
     * 最新一条是**发送失败的那句提问**时，「重新生成」必须重发这一句。
     *
     * 往回找上一条提问会重发另一句话——用户按的是这一条的气泡。
     */
    @Test
    fun `重新生成对失败的那句提问是重发它自己`() = runTest(dispatcher.scheduler) {
        val ok = ChatMessage(role = ChatRole.user, content = "早就成功的一句")
        val okReply = ChatMessage(role = ChatRole.assistant, content = "它的答复")
        val failed = ChatMessage(role = ChatRole.user, content = "没送达的一句", failed = true)
        whenever(chatService.getHistory()).thenReturn(listOf(ok, okReply, failed))
        wheneverBlocking { chatService.retryMessage(any<ChatMessage>()) }
            .thenReturn(Result.success(failed to okReply))

        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.Regenerate(failed.id))
        vm.advance()

        verify(chatService).retryMessage(argThat<ChatMessage> { id == failed.id })
    }

    /**
     * /compact 的判据在 VM 这一层的落点：整条输入是命令才执行压缩。
     *
     * 走偏的两种写法都"看起来能用"：把命令当普通消息发出去（模型会去解释 /compact 是什么），
     * 或者反过来把含 compact 的正常句子当命令吞掉（用户那句话既没发出也没入史）。
     */
    @Test
    fun `输入框里的 compact 命令走压缩而不是发一条消息`() = runTest(dispatcher.scheduler) {
        wheneverBlocking { chatService.compactContext() }.thenReturn(
            Result.success(
                ChatService.CompactOutcome(
                    summary = ChatMessage(role = ChatRole.assistant, content = "【前情摘要】…"),
                    foldedCount = 8,
                    keptCount = 6,
                )
            )
        )

        val vm = ChatViewModel(application)
        vm.onEvent(ChatEvent.SendMessage("/compact"))
        vm.advance()

        verify(chatService, never()).sendMessage(any<ChatMessage>(), anyOrNull())
        verifyBlocking(chatService) { compactContext() }
        // 提示报的是"收拢多少、留着多少"。原先这里断言的是副本文件名——
        // 分层之后原文从来没被删，副本机制已删，提示再报文件名等于继续骗用户"那东西被替换掉了"
        val notice = requireNotNull(vm.state.value.notice)
        assertTrue("提示要报出收拢条数: $notice", notice.contains("8"))
        assertTrue("提示要报出保留条数: $notice", notice.contains("6"))
    }

    @Test
    fun `句子里带 compact 这个词照常发给模型`() = runTest(dispatcher.scheduler) {
        wheneverBlocking { chatService.sendMessage(any<ChatMessage>(), anyOrNull()) }
            .thenReturn(
                Result.success(
                    ChatMessage(ChatRole.user, "帮我 compact 一下") to reply(ChatMessage(ChatRole.user, "帮我 compact 一下"))
                )
            )

        val vm = ChatViewModel(application)
        vm.onEvent(ChatEvent.SendMessage("帮我 compact 一下"))
        vm.advance()

        verify(chatService).sendMessage(
            argThat<ChatMessage> { content == "帮我 compact 一下" },
            anyOrNull()
        )
        verify(chatService, never()).compactContext()
    }

    @Test
    fun `菜单里的 compact 与命令走同一条路`() = runTest(dispatcher.scheduler) {
        wheneverBlocking { chatService.compactContext() }.thenReturn(
            Result.failure(IllegalStateException("对话还短（4 条），压缩省不出什么"))
        )

        val vm = ChatViewModel(application)
        vm.onEvent(ChatEvent.CompactContext)
        vm.advance()

        verifyBlocking(chatService) { compactContext() }
        assertTrue(
            "失败要原话报给用户，不能吞掉: " + vm.state.value.error,
            vm.state.value.error!!.contains("还短")
        )
    }

    /** 填了才检查，而且用的就是用户填的那个地址——不留第二处出厂默认。 */
    @Test
    fun `填了地址时启动按它检查一次`() = runTest(dispatcher.scheduler) {
        val url = "https://api.github.com/repos/example/my-fork/releases/latest"
        whenever(settingsManager.isAutoUpdateCheckEnabled()).thenReturn(true)
        whenever(settingsManager.getUpdateCheckUrl()).thenReturn(url)

        ChatViewModel(application).advance()

        verifyBlocking(updateChecker) { check(url) }
    }

    // ── 撤销窗口 ──────────────────────────────────────

    @Test
    fun `清除对话后可在撤销窗口内还原历史`() = runTest(dispatcher.scheduler) {
        val history = listOf(
            ChatMessage(role = ChatRole.user, content = "你好", timestamp = 1_000L),
            ChatMessage(role = ChatRole.assistant, content = "喵~", timestamp = 2_000L)
        )
        val snapshot = com.meapet.mobile.chat.ChatService.ClearSnapshot(history, null)
        whenever(chatService.snapshotForClear()).thenReturn(snapshot)
        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.ClearConversation)
        dispatcher.scheduler.runCurrent()

        assertTrue(vm.state.value.messages.isEmpty())
        assertTrue(
            "清空后应留下可撤销快照",
            vm.state.value.pendingUndo is ChatUndo.ClearConversation
        )

        vm.undoPending()
        vm.advance()

        verify(chatService).restoreHistory(snapshot)
        assertEquals(history, vm.state.value.messages)
        assertNull(vm.state.value.pendingUndo)
    }

    @Test
    fun `撤销窗口到期后丢弃快照不再还原`() = runTest(dispatcher.scheduler) {
        whenever(chatService.snapshotForClear()).thenReturn(
            com.meapet.mobile.chat.ChatService.ClearSnapshot(
                listOf(ChatMessage(role = ChatRole.user, content = "你好", timestamp = 1_000L)),
                null
            )
        )
        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.ClearConversation)
        dispatcher.scheduler.runCurrent()
        assertNotNull(vm.state.value.pendingUndo)

        // 窗口走完：快照作废，不能再还原
        dispatcher.scheduler.advanceTimeBy(UNDO_WINDOW_MS + 1)
        dispatcher.scheduler.runCurrent()

        assertNull("到期后快照应丢弃", vm.state.value.pendingUndo)
        verify(chatService, never()).restoreHistory(any())
    }

    @Test
    fun `清除全部记忆后可撤销并还原条目与轮数`() = runTest(dispatcher.scheduler) {
        val memories = listOf(
            MemoryItem(id = "m1", content = "喜欢下雨天", type = MemoryType.SHORT_TERM),
            MemoryItem(id = "m2", content = "猫叫 Mea", type = MemoryType.FACTUAL)
        )
        wheneverBlocking { memoryManager.getAllMemories() }.thenReturn(memories)
        whenever(settingsManager.getExchangeCount()).thenReturn(7)
        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.ClearMemory)
        dispatcher.scheduler.runCurrent()

        assertTrue(
            "清空后应留下可撤销快照",
            vm.state.value.pendingUndo is ChatUndo.ClearMemory
        )

        vm.undoPending()
        vm.advance()

        verifyBlocking(memoryManager) { restoreAll(memories) }
        verifyBlocking(settingsManager) { setExchangeCount(7) }
        assertNull(vm.state.value.pendingUndo)
    }

    @Test
    fun `发送新消息会作废清除对话的撤销窗口`() = runTest(dispatcher.scheduler) {
        whenever(chatService.snapshotForClear()).thenReturn(
            com.meapet.mobile.chat.ChatService.ClearSnapshot(
                listOf(ChatMessage(role = ChatRole.user, content = "旧消息", timestamp = 1_000L)), null
            )
        )
        wheneverBlocking { chatService.sendMessage(any<ChatMessage>(), anyOrNull()) }
            .thenReturn(Result.failure(RuntimeException("network")))
        val vm = ChatViewModel(application)
        vm.advance()

        vm.onEvent(ChatEvent.ClearConversation)
        dispatcher.scheduler.runCurrent()
        assertNotNull(vm.state.value.pendingUndo)

        vm.onEvent(ChatEvent.SendMessage("新消息"))
        dispatcher.scheduler.runCurrent()

        // 新消息已产生：再撤销会把这条新消息一起抹掉，因此旧窗口必须作废
        assertNull("发送新消息后快照应作废", vm.state.value.pendingUndo)
        verify(chatService, never()).restoreHistory(any())
    }
}
