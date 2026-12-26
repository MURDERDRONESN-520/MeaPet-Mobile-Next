/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 * Copyright (c) 2026 白喵喵喵喵
 * Copyright (c) 2026 MuXue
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

package com.meapet.mobile.viewmodel

import android.util.Log
import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meapet.mobile.R
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ChatService
import com.meapet.mobile.chat.ChatUiState
import com.meapet.mobile.chat.ChatUndo
import com.meapet.mobile.chat.HistoryPager
import com.meapet.mobile.chat.RetryTargetUnavailableException
import com.meapet.mobile.chat.UnstoredChatInputException
import com.meapet.mobile.chat.selectRetryTurn
import com.meapet.mobile.chat.SystemBubblePolicy
import com.meapet.mobile.chat.UpdateNoticeUi
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.core.undoWindowMs
import com.meapet.mobile.live2d.Live2dDelegate
import com.meapet.mobile.live2d.PetTapMessages
import com.meapet.mobile.screen.ScreenAskOutcome
import com.meapet.mobile.screen.ScreenKeywordTrigger
import com.meapet.mobile.update.UpdateCheckResult
import com.meapet.mobile.update.UpdateChecker
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.yield

/**
 * 单条系统气泡的生命周期状态。
 *
 * @property deadlineMs 到期移除时刻（[SystemClock.elapsedRealtime] 基准，单调不受改表影响）
 * @property job 到期移除任务
 * @property reduceCount 已被「挤旧」扣减的次数（上限 [SystemBubblePolicy.MAX_REDUCE_COUNT]）
 */
private data class BubbleLife(
    val deadlineMs: Long,
    val job: Job,
    val reduceCount: Int
)

/**
 * 聊天界面 ViewModel。
 *
 * ## 职责
 * - 持有 [ChatUiState] 并通过 StateFlow 暴露给 UI；
 * - 处理 [ChatEvent] 用户交互事件；
 * - 调用 [ChatService] 发送消息；
 *
 * ## 生命周期
 * - 通过 AndroidViewModel 获取 Application Context；
 * - 从 [MeaPetApplication.container] 获取依赖。
 */
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val container = MeaPetApplication.from(application)

    /** 聊天页的两个入口（附件 / 导出）这次走内置选择器还是 SAF（built-in-file-picker，现读不快照）。 */
    fun useBuiltinFilePicker(): Boolean =
        com.meapet.mobile.storage.FilePickerGate.useBuiltin(
            container.settingsManager.isBuiltinFilePickerEnabled()
        )
    private val chatService: ChatService = container.chatService
    private val updateChecker: UpdateChecker = container.updateChecker

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()
    internal val streamingPreview get() = chatService.streamingPreview

    /** 在途发送任务；清空会话时取消，避免回复回写到已清空的会话。 */
    private var sendJob: Job? = null

    /**
     * 发送/重试/清除的代次（llz 3adf7df）：每次新操作自增。
     * 取消是异步的，被顶替的旧协程随后才跑到取消分支；旧协程只在代次未变时把
     * isLoading 收回 false，被新任务顶替时状态归新操作所有，不能重置。
     */
    private var sendGeneration = 0L
    // Only explicit preflight failures may retry user input that never reached persistent history.
    private val unstoredRetryTurns = mutableSetOf<String>()

    /**
     * 用户主动打断的发送轮 id（cancel-interrupted-transcript）：sendMessage 的取消分支
     * 据此走"干净中断"——不标 failed、不弹错误卡（人裁 2026-12-05，对齐 DSH agent.ts:454-463）。
     */
    private val interruptedSendTurns = mutableSetOf<String>()

    /**
     * 当前被 dispatcher 认领的 turn（inbox 真排队后，连发会有多条乐观 user 同时在屏上，
     * 不能再拿"最后一条 user"判 fragment 归属，否则中间正文会被错判丢弃）。
     */
    @Volatile
    private var activeTurnId: String? = null

    /** 撤销窗口的到期定时器（窗口内撤销会取消它）。 */
    private var undoTimer: Job? = null

    /** 快照唯一标识递增源：同一操作连续触发时让 UI 的撤销条重新弹出。 */
    private var undoSeq = 0L

    /** 本机撤销窗口时长（无障碍开启时由系统建议值延长）。 */
    private val undoWindow: Long by lazy { undoWindowMs(getApplication()) }

    init {
        // 连发气泡（ec61c8b）：工具轮附带正文时由 ChatService 回调，立即上屏一条助手气泡。
        // 代次保护——被新发送/重试/清除顶替的旧轮片段不写回（与 sendMessage 的回调同口径）。
        chatService.onTurnStarted = { turnId -> activeTurnId = turnId }
        chatService.onTurnEnded = { turnId -> if (activeTurnId == turnId) activeTurnId = null }
        chatService.onVisibleFragment = { fragment ->
            val generationAtFragment = sendGeneration
            if (fragment.turnId == activeTurnId && generationAtFragment == sendGeneration) {
                _state.update { current ->
                    if (current.messages.any { it.id == fragment.id }) current
                    else current.copy(messages = current.messages + fragment)
                }
            }
        }
        // 打断落库的半截回复即时上屏（cancel-interrupted-transcript）：
        // ChatService 已把它以 interrupted 档入史，这里追加气泡不等 reload。
        chatService.onInterruptedAssistant = { msg ->
            _state.update { current ->
                if (current.messages.any { it.id == msg.id }) current
                else current.copy(messages = current.messages + msg)
            }
        }
        // 语义检索运行时故障（error-passthrough A8，人裁 2026-12-18）：不拦发送——本轮回复照常上屏，
        // 判语写进现成的错误卡（正常消息报错的同一条通路，不造轮子）。
        // 不挂 errorRetryTargetId：这张卡只 dismiss，重试按钮只属于发送失败。
        chatService.onKnowledgeSearchFault = { message ->
            _state.update { current -> current.copy(error = message) }
        }
        // 上下文用量横条：每次请求后回传的实测读数，写进 state 并落盘——
        // 下次启动直接读回来显示，不另发请求（人裁 2026-11-26）。
        chatService.onContextUsage = { usage ->
            _state.update { it.copy(contextUsage = usage) }
            viewModelScope.launch {
                runCatching {
                    settingsManager.setContextUsage(
                        kotlinx.serialization.json.Json.encodeToString(
                            com.meapet.mobile.chat.ContextUsage.serializer(), usage
                        )
                    )
                }
            }
        }
        // 跨启动恢复：上次请求留下的用量读数直接显示（它回答的就是"当前这份会话装了多少"）。
        runCatching {
            settingsManager.getContextUsage().takeIf { it.isNotBlank() }?.let { text ->
                _state.update {
                    it.copy(
                        contextUsage = kotlinx.serialization.json.Json.decodeFromString(
                            com.meapet.mobile.chat.ContextUsage.serializer(), text
                        )
                    )
                }
            }
        }
        // 初始化时从 ConversationManager 加载已有消息
        val existingMessages = chatService.getDisplayHistory()
        if (existingMessages.isNotEmpty()) {
            _state.update { it.copy(messages = existingMessages) }
        }
        // 跨路由恢复（DSH：前端从最后 request/header 初始化选择）：
        // 只在当前选择的 provider 已失效时才用事件日志恢复，避免覆盖用户主动选择。
        viewModelScope.launch {
            val store = container.providerStore ?: return@launch // 测试容器/无多 provider 配置：跳过恢复
            val valid = store.providersSnapshot().map { it.id }.toSet()
            val current = settingsManager.getModel()
            val currentProvider = store.providerForModel(current)?.id
            if (currentProvider != null && currentProvider !in valid) {
                chatService.resumeSelectionFromEvents(valid)?.let { resume ->
                    // 仅回写选择（key/url/protocol/effort 由 ProviderStore 按 provider 现取）
                    val provider = store.providersSnapshot().firstOrNull { it.id == resume.provider } ?: return@let
                    settingsManager.writeCurrentSelection(com.meapet.mobile.settings.CurrentSelection(
                        apiKey = store.keyFor(resume.provider),
                        apiUrl = provider.apiUrl,
                        model = resume.model,
                        protocol = com.meapet.mobile.client.model.ProtocolKind.from(provider.protocol),
                        effort = store.defaultEffortFor(resume.provider, resume.model),
                    ))
                    container.reloadClient()
                    Log.i("ChatViewModel", "resumed selection from last request/header: ${resume.provider}/${resume.model}")
                }
            }
        }
        // 等启动预热（磁盘加载会话历史/记忆）完成后刷新消息列表：
        // ViewModel 往往先于异步加载完成而创建，此时 getHistory() 还是空的。
        // 归档段有无的判断也在 join 之后：库形态下迁移发生首次加载里，
        // 提前问 archivedMonths() 会拿到假空，把"往回翻"入口永远藏掉。
        viewModelScope.launch {
            container.warmUpJob.join()
            if (chatService.archivedMonths().isNotEmpty()) {
                _state.update { it.copy(hasMoreHistory = true) }
            }
            val restored = chatService.getDisplayHistory()
            if (restored.isNotEmpty()) {
                _state.update { current ->
                    current.copy(messages = mergeWithHistory(restored, current.messages))
                }
                // 首日回填：FIRST_CHAT_DATE 是本轮才加的键，老用户早就有对话却从没落过首日，
                // 相处组件会永远显示占位「—」（人 2026-11-08 装机报出）。
                // 取历史最早时间戳补落一次；ensureFirstChatDate 只在未落时写，反复启动幂等。
                val earliest = restored.minOfOrNull { it.timestamp }
                if (earliest != null && earliest > 0L) {
                    container.settingsManager.ensureFirstChatDate(earliest)
                }
            }
            // 首屏历史就绪：允许 UI 做无动画初始定位，避免先滚到 35 条窗口底部、
            // 随后首屏插入更早消息又把视图停在半途（llz c1f8536 同类问题）。
            _state.update { it.copy(initialLoadDone = true) }
        }

        // 导入（以及它的失败回滚）会整体替换 ConversationManager 的内容，
        // 那是本 VM 看不见的外部改动——不重读就继续显示旧对话，直到进程重启。
        // 这里刻意用**严格替换**而不是 [reloadHistory] 的合并：导入语义是"以包内为准"，
        // 把旧副本留在尾部等于没换；[reloadHistory] 的空历史早退也正好不适用于
        // "包里就是一段空对话"这一格。
        viewModelScope.launch {
            container.conversationManager.snapshotRevision
                .drop(1)
                .collect {
                    unstoredRetryTurns.clear()
                    _state.update { it.copy(messages = chatService.getDisplayHistory(), error = null, errorRetryTargetId = null) }
                }
        }

        // 续战：上局还没完就退出过 App，把存档摆回去
        viewModelScope.launch {
            restoreGame()?.let { host ->
                gameHost = host
                // 只恢复局面不自动开屏：记忆页保持安静，点组件/敲命令才进入
            }
        }

        // 监听 Live2D 触摸分区事件→添加系统消息气泡
        // 每条气泡独立生命周期，从产生开始倒计时 7 秒。
        // 新消息到达时按位置扣除旧气泡的剩余寿命（扣的是「还剩多久」，不是重新计时）：
        //   position 1-3（最新）→ 不扣
        //   position 4-5          → 扣 2 秒
        //   position 6+（最旧）→ 扣 4 秒（首次扣 2 秒 + 再次扣 2 秒）
        viewModelScope.launch {
            // msgId → 气泡生命周期（到期时刻 / 移除Job / 已扣减次数）
            // 线程约束：lifeMap 无同步，安全性依赖「所有读写都经 viewModelScope.launch
            // 运行在 Dispatchers.Main.immediate 单线程上」这一前提（collect 协程写、
            // scheduleRemove 协程删）。若未来把任一访问挪到别的调度器，必须改用
            // Mutex / actor 保护，否则会并发修改非线程安全 Map。
            val lifeMap = LinkedHashMap<String, BubbleLife>()

            PetTapMessages.tapMessageEvent.collect { text ->
                val newMsg = ChatMessage(role = ChatRole.system, content = text)
                _state.update { it.copy(messages = it.messages + newMsg) }

                // 本轮统一取一次「现在」，保证新气泡定寿命与旧气泡扣寿命同基准
                val now = SystemClock.elapsedRealtime()

                // 为本条启动独立倒计时，初始寿命见 SystemBubblePolicy
                val job = scheduleRemove(lifeMap, newMsg.id, SystemBubblePolicy.BASE_LIFE_MS)
                lifeMap[newMsg.id] = BubbleLife(now + SystemBubblePolicy.BASE_LIFE_MS, job, 0)

                // 重新排位：按 timestamp 降序（最新在前），重新分配剩余寿命
                val sysIds = _state.value.messages
                    .filter { it.role == ChatRole.system }
                    .sortedByDescending { it.timestamp }
                    .map { it.id }

                sysIds.forEachIndexed { index, id ->
                    val position = index + 1 // 1 = 最新
                    val entry = lifeMap[id] ?: return@forEachIndexed

                    // 按排位扣减剩余寿命（策略见 SystemBubblePolicy）
                    val (newDeadline, newCount) = SystemBubblePolicy.computeNextDeadline(
                        deadlineMs = entry.deadlineMs,
                        nowMs = now,
                        reduceCount = entry.reduceCount,
                        position = position
                    )

                    if (newDeadline != entry.deadlineMs) {
                        entry.job.cancel()
                        val newJob = scheduleRemove(lifeMap, id, newDeadline - now)
                        lifeMap[id] = BubbleLife(newDeadline, newJob, newCount)
                    }
                }
            }
        }

        // 启动时静默检测一次：仅在有新版本时提示，失败不打扰。
        // 受设置页「启动自动检查更新」开关控制（默认开启）。
        // 地址一格是用户自填的（空 = 不检查）：没填就连请求都不发，静默是这里的默认。
        val updateUrl = container.settingsManager.getUpdateCheckUrl()
        if (updateUrl.isNotBlank() && container.settingsManager.isAutoUpdateCheckEnabled()) {
            viewModelScope.launch {
                when (val result = updateChecker.check(updateUrl)) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        _state.update {
                            it.copy(
                                updateNotice = UpdateNoticeUi(
                                    message = text(R.string.update_new_version_fmt, result.release.versionName),
                                    url = result.release.htmlUrl
                                )
                            )
                        }
                    }
                    is UpdateCheckResult.UpToDate,
                    is UpdateCheckResult.Failed -> Unit
                }
            }
        }
    }

    /**
     * 重新从会话历史加载消息列表。
     *
     * 悬浮窗期间对话发生在共享的 [ChatService]（同一 ConversationManager）里，
     * 本 ViewModel 的内存状态不会自动同步；后台切前台时调用一次，把最新历史合并
     * 进列表。
     *
     * ## 合并规则（修复长对话错位）
     * 服务侧返回的列表可能**比本 VM 内存里的短**——归档切走了旧段、多选删除撤掉了旧条
     * （分层改造之前第三个原因才是真凶：滑动窗口把旧消息裁掉了，那已经是历史的一部分，
     * 现在预算没有这个权力）。若用「history + 所有不在 history 的消息」重建，
     * 这些消失的旧消息会被误判为"新消息"拼到列表末尾 → 顺序错乱。
     *
     * 正确合并：**以 history 最后一个 id 为分界**——history 之前的消息一律以 history 为准
     * （丢弃本 ViewModel 里已落后的旧副本）；history 之后才是真正的新追加（乐观消息、
     * 触摸系统气泡），按原顺序保留在尾部。历史本身保证有序（同源 ConversationManager）。
     */
    fun reloadHistory() {
        if (_state.value.isLoading) return
        val history = chatService.getDisplayHistory()
        if (history.isEmpty()) return
        _state.update { cur ->
            cur.copy(messages = mergeWithHistory(history, cur.messages))
        }
    }

    /**
     * 把会话历史合并进当前 UI 消息列表（[reloadHistory] 与启动预热共用）。
     *
     * 服务侧返回的列表可能**比本 VM 内存里的短**——归档切走了旧段、多选删除撤掉了旧条
     * （分层改造之前第三个原因才是真凶：滑动窗口把旧消息裁掉了，那已经是历史的一部分，
     * 现在预算没有这个权力）。若用「history + 所有不在 history 的消息」重建，
     * 这些消失的旧消息会被误判为"新消息"拼到列表末尾 → 顺序错乱。
     *
     * 正确合并：**以 history 最后一个 id 为分界**——history 之前的消息一律以 history 为准
     * （丢弃本 ViewModel 里已落后的旧副本）；history 之后才是真正的新追加（乐观消息、
     * 触摸系统气泡），按原顺序保留在尾部。历史本身保证有序（同源 ConversationManager）。
     */
    internal fun mergeWithHistory(history: List<ChatMessage>, current: List<ChatMessage>): List<ChatMessage> {
        if (history.isEmpty()) return current
        val lastHistoryId = history.last().id
        val historyIds = history.mapTo(HashSet()) { it.id }
        val idxInCurrent = current.indexOfLast { it.id == lastHistoryId }
        val tailExtra = if (idxInCurrent >= 0) {
            // current 里位于该分界之后的都是新追加，按原顺序保留
            current.drop(idxInCurrent + 1)
        } else {
            // 分界消息在当前列表里找不到（极端情况：history 整体都领先于 current），
            // 保守起见保留 current 末尾最近的几条（系统气泡等短生命周期消息）。
            // 必须再按时间戳过滤：本分支下"末尾几条"里可能混着已经在历史里、
            // 只是 id 不同的副本（如失败发送残留的同一句话），只保留确实比历史
            // 更新的消息，才符合"history 之后才是新追加"这一合并前提。
            val lastHistoryTs = history.last().timestamp
            current.takeLast(5).filter { it.timestamp > lastHistoryTs }
        }
        // 去重：tailExtra 里若已包含 history 中出现的 id（如悬浮窗已落库），去掉
        val tailExtraDeduped = tailExtra.filter { it.id !in historyIds }
        return history + tailExtraDeduped
    }

    /**
     * 更新 Live2D 触摸分区开关。
     *
     * 仅聊天页启用（设置页/隐私页禁止触摸穿透触发语音），由 ChatScreen 页面切换时调用。
     */
    /**
     * 待翻的归档片队列。空 = 还没初始化或已翻到头。
     *
     * 翻页进度记在 VM 而不是 store/manager 里，是因为它属于"这个人这次翻到哪了"，
     * 不属于数据本身——换台设备重进，从头翻才是对的。
     */
    /**
     * 还没翻出来的归档池（由旧到新）。null = 本次会话还没读盘，[loadOlderHistory] 第一次
     * 触发时读一次；空列表 = 真的翻到头了。这两个状态必须分开写——旧实现拿"列表空了"
     * 同时表达这两件事，于是翻到最后一片会重扫一遍片目录，把已翻出的月份又摆回来。
     */
    private var olderPool: List<ChatMessage>? = null
    private var loadingOlder = false

    /** 上滑翻更早的归档历史，**按轮次取页**。翻到头就把 [ChatUiState.hasMoreHistory] 落下来，别再挂钩子。 */
    fun loadOlderHistory() {
        if (loadingOlder) return
        viewModelScope.launch {
            loadingOlder = true
            try {
                val pool = olderPool ?: chatService.loadOlderPool()
                if (pool.isEmpty()) {
                    olderPool = pool
                    _state.update { it.copy(hasMoreHistory = false) }
                    return@launch
                }
                val taken = HistoryPager.takePage(pool)
                olderPool = taken.remaining
                Log.i(TAG, "Paged in ${taken.page.size} older message(s), ${taken.remaining.size} left in archive pool")
                _state.update { cur ->
                    cur.copy(
                        // 去重是必需的：一条消息若在归档前被 /compact 留在活动片里，
                        // 两片就都有它，列表会撞重复 key 直接崩
                        olderMessages = (taken.page + cur.olderMessages).distinctBy { it.id },
                        hasMoreHistory = taken.remaining.isNotEmpty(),
                    )
                }
            } finally {
                loadingOlder = false
            }
        }
    }

    fun updateZoneTouchEnabled(enabled: Boolean) {
        Live2dDelegate.getInstance().zoneTouchEnabled = enabled
    }

    /**
     * 更新「立绘在不在台上」。档3 白区铺满全屏，形象被整个盖住，此时触摸区要
     * 抛弃所有收到的输入（人 2026-11-16 裁），否则点一片纯白会放出看不见的宠物说话。
     */
    fun updatePetOnStage(onStage: Boolean) {
        Live2dDelegate.getInstance().petOnStage = onStage
    }

    /**
     * 处理 UI 事件。
     */
    fun onEvent(event: ChatEvent) {
        when (event) {
            is ChatEvent.SendMessage -> sendMessage(event.content)
            is ChatEvent.UpdateInput -> updateInput(event.text)
            is ChatEvent.AddAttachment -> addAttachment(event.uri)
            is ChatEvent.RemoveAttachment -> removePendingAttachment(event.refId)
            is ChatEvent.ClearConversation -> clearConversation()
            is ChatEvent.CompactContext -> compactContext()
            is ChatEvent.RetryLastMessage -> retryLastMessage()
            is ChatEvent.RetryMessage -> retryMessageById(event.id)
            is ChatEvent.Regenerate -> regenerate(event.messageId)
            is ChatEvent.RecallMessage -> recallMessages(listOf(event.id))
            is ChatEvent.RecallMessages -> recallMessages(event.ids)
            is ChatEvent.Rewind -> rewind(event.fromLast)
            is ChatEvent.Export -> exportConversation(event.uri)
            is ChatEvent.EditMessage -> editMessage(event.id, event.content)
            is ChatEvent.DismissError -> dismissError()
            is ChatEvent.InterruptTurn -> interruptTurn()
            is ChatEvent.OpenGame -> openGame(event.type)
            is ChatEvent.CloseGame -> closeGame()
            is ChatEvent.DismissMemoryInfo -> dismissMemoryInfo()
            is ChatEvent.DismissUpdateNotice -> dismissUpdateNotice()
            is ChatEvent.DismissNotice -> _state.update { it.copy(notice = null) }
            is ChatEvent.OpenChat -> _state.update { it.copy(chatOpenRequest = it.chatOpenRequest + 1) }
            is ChatEvent.OpenChatTier2 -> _state.update {
                it.copy(chatOpenRequest = it.chatOpenRequest + 1, talkTier2Request = it.talkTier2Request + 1)
            }
        }
    }

    // ── 事件处理 ──────────────────────────────────────

    /**
     * 斜杠命令分流。返回 true = 输入是一条已知命令且已执行（调用方只管清输入框）；
     * false = 不是命令，调用方按普通话往下走。
     *
     * 判据全部收口在 [SlashCommand]：裸命令精确匹配；唯独 /rewind 还带一个正整数参数
     * （`/rewind 3`）——这是唯一有参命令，含其他空格内容的「/context 讲讲」一律
     * 当普通话发。
     */
    private fun dispatchSlashCommand(content: String): Boolean {
        val sc = com.meapet.mobile.chat.SlashCommand
        return when {
            sc.isBare(content, sc.PROVIDER) -> {
                _state.update { it.copy(providerOpenRequest = it.providerOpenRequest + 1) }
                true
            }
            // /model 无参开分组列表；/model [provider/]model 直接切换（dsh-tui 语义）
            isModelCommand(content) -> { handleModelCommand(content); true }
            sc.isCompact(content) -> { compactContext(); true }
            sc.isBare(content, sc.CLEAR) -> { clearConversation(); true }
            sc.isBare(content, sc.DIARY) -> { openDiary(); true }
            sc.isBare(content, sc.NOTES) -> { openNotes(); true }
            sc.isBare(content, sc.AFFECTION) -> { openAffection(); true }
            sc.isBare(content, sc.RETRY) -> { retryLatestInput(); true }
            sc.isBare(content, sc.CONTEXT) -> { showContextUsage(); true }
            sc.isBare(content, sc.EXPORT) -> { requestConversationExport(); true }
            sc.isBare(content, sc.GOMOKU) -> { openGame(com.meapet.mobile.game.GameType.GOMOKU); true }
            sc.isBare(content, sc.XIANGQI) -> { openGame(com.meapet.mobile.game.GameType.XIANGQI); true }
            sc.isBare(content, sc.LUDO) -> { openGame(com.meapet.mobile.game.GameType.LUDO); true }
            sc.isBare(content, sc.GO) -> { openGame(com.meapet.mobile.game.GameType.GO); true }
            sc.isBare(content, sc.CHESS) -> { openGame(com.meapet.mobile.game.GameType.CHESS); true }
            sc.isBare(content, sc.QUIT) -> { requestExit(); true }
            else -> sc.rewindCount(content)?.let { rewind(it); true } ?: false
        }
    }

    /** UI（ModelPickerDialog）选中模型后调用：写老 model 键 + 镜像 + reload。 */
    fun selectCurrentModel(providerId: String, modelId: String) {
        viewModelScope.launch {
            val store = container.providerStore
            val p = store.providersSnapshot().firstOrNull { it.id == providerId } ?: return@launch
            // 显式选过的档位：新模型支持该档则保留，否则回落新模型默认档（dsh: ?? defaultEffort）
            val explicit = _state.value.explicitEffort
            val effort = if (explicit != null && store.effortsFor(providerId, modelId).containsKey(explicit)) {
                store.effortWire(providerId, modelId, explicit)
            } else {
                store.defaultEffortFor(providerId, modelId)
            }
            settingsManager.writeCurrentSelection(com.meapet.mobile.settings.CurrentSelection(
                apiKey = store.keyFor(providerId),
                apiUrl = p.apiUrl,
                model = modelId,
                protocol = com.meapet.mobile.client.model.ProtocolKind.from(p.protocol),
                effort = effort,
            ))
            container.reloadClient()
            probeEffortIfNeeded(providerId, modelId) // 未知模型探测档位（命中即止、落盘复用）
            _state.update { it.copy(notice = "已切换模型：$modelId", explicitEffort = explicit?.takeIf {
                store.effortsFor(providerId, modelId).containsKey(it)
            }) }
        }
    }

    /**
     * 未知模型（catalog 无档位表）选择时探测：默认档 medium 命中即止，
     * 被 400 拒或响应无 reasoning 则降级 low/minimal/none；结果落盘复用，不每次重探（人裁）。
     * 生效判定以「响应 reasoning 是否缺席」互校，不只看 HTTP 200。
     */
    private suspend fun probeEffortIfNeeded(providerId: String, modelId: String) {
        val store = container.providerStore
        if (store.effortsFor(providerId, modelId).isNotEmpty()) return // 已声明档位表 → 不探测
        val p = store.providersSnapshot().firstOrNull { it.id == providerId } ?: return
        val protocol = com.meapet.mobile.client.model.ProtocolKind.from(p.protocol)
        val msg = listOf(com.meapet.mobile.client.model.ApiRequest.textMessage("user", "hi"))
        for (level in listOf("medium", "low", "minimal", "none")) {
            val body = com.meapet.mobile.client.model.ApiRequest.chatCompletionFor(
                protocol = protocol, model = modelId, messages = msg,
                maxTokens = 64, effort = level, // 留足预算让思考输出，避免误判"无思考"
            )
            try {
                val response = container.apiClient.chatCompletion(body, modelId)
                val reasoning = com.meapet.mobile.client.model.ApiResponse.chatReasoningFor(protocol, response)
                if (reasoning.isNullOrBlank()) continue // 响应无思考证据 → 该档未生效，降级再试
                store.saveProbedEffort(providerId, modelId, level)
                settingsManager.writeCurrentSelection(settingsManager.currentSelection().copy(effort = level))
                container.reloadClient()
                _state.update { it.copy(notice = "已探测思考档位：$level", explicitEffort = level) }
                return
            } catch (e: com.meapet.mobile.client.exception.ApiException) {
                if (e.statusCode != 400) return
            } catch (e: Exception) {
                return
            }
        }
        // 全档位都没有思考证据：落 off，下次不再重探（不谎报已开）
        store.saveProbedEffort(providerId, modelId, "off")
    }

    /**
     * UI（ModelPickerDialog 展开档位）显式选档：人指定了具体模型+档位（数据齐全），
     * 完整写镜像（含切到该模型），避免展开非当前模型时档位错配到当前模型上。
     */
    fun selectEffort(providerId: String, modelId: String, level: String) {
        viewModelScope.launch {
            val store = container.providerStore
            val p = store.providersSnapshot().firstOrNull { it.id == providerId } ?: return@launch
            if (p.models.none { it.id == modelId }) return@launch
            settingsManager.writeCurrentSelection(com.meapet.mobile.settings.CurrentSelection(
                apiKey = store.keyFor(providerId),
                apiUrl = p.apiUrl,
                model = modelId,
                protocol = com.meapet.mobile.client.model.ProtocolKind.from(p.protocol),
                effort = store.effortWire(providerId, modelId, level),
            ))
            container.reloadClient()
            _state.update { it.copy(explicitEffort = level, notice = "已选模型 $modelId · 档位 $level") }
        }
    }

    /** /model 或其带参形式（/model p/m、/model m）——整条命令形状判定。 */
    private fun isModelCommand(content: String): Boolean {
        val t = content.trim()
        return t.equals(com.meapet.mobile.chat.SlashCommand.MODEL, ignoreCase = true) ||
            t.startsWith(com.meapet.mobile.chat.SlashCommand.MODEL + " ", ignoreCase = true)
    }

    /**
     * /model 命令：
     * - 无参 → 弹分组列表；
     * - `/model [provider/]model [effort]` → 切模型并可显式指定思考档位（第三段）。
     * 档段不依赖 catalog 是否声明档位表——任何模型都能显式指定（off → 不发送，其余 → wire 值）。
     * 选中写老 model 键（兼容层统一接口）+ 镜像 key/url/protocol/effort + reload client。
     */
    private fun handleModelCommand(content: String) {
        val arg = content.trim().removePrefix(com.meapet.mobile.chat.SlashCommand.MODEL).trim()
        if (arg.isEmpty()) {
            _state.update { it.copy(modelPickerRequest = it.modelPickerRequest + 1) }
            return
        }
        // 第三段 = 思考档位（空格分隔）；前两段仍是 provider/model
        val tokens = arg.split(Regex("\\s+"), limit = 3)
        val modelPart = tokens[0]
        val effortLevel = tokens.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        val store = container.providerStore
        val providers = store.providersSnapshot()
        val parts = modelPart.split("/", limit = 2)
        val match = if (parts.size == 2) {
            providers.firstOrNull { p ->
                p.id.equals(parts[0], ignoreCase = true) &&
                    p.models.any { m -> m.id.equals(parts[1], ignoreCase = true) }
            }
        } else {
            providers.firstOrNull { p -> p.models.any { m -> m.id.equals(modelPart, ignoreCase = true) } }
        }
        if (match == null) {
            _state.update { it.copy(notice = "未找到模型：$modelPart（用 /model 查看可用模型）") }
            return
        }
        val modelId = if (parts.size == 2) {
            match.models.first { it.id.equals(parts[1], ignoreCase = true) }.id
        } else {
            match.models.first { it.id.equals(modelPart, ignoreCase = true) }.id
        }
        viewModelScope.launch {
            // 第三段显式给的档位直接当 wire 写中间层（off→空串，其余→原值）；
            // 没给则保留已显式选的（新模型声明档位表且支持时）或回落默认档。
            val explicit = effortLevel
            val effort = when {
                effortLevel != null -> store.effortWire(match.id, modelId, effortLevel)
                else -> {
                    val prev = _state.value.explicitEffort
                    if (prev != null && store.effortsFor(match.id, modelId).containsKey(prev)) {
                        store.effortWire(match.id, modelId, prev)
                    } else store.defaultEffortFor(match.id, modelId)
                }
            }
            val effectiveExplicit = effortLevel ?: _state.value.explicitEffort?.takeIf {
                store.effortsFor(match.id, modelId).containsKey(it)
            }
            settingsManager.writeCurrentSelection(com.meapet.mobile.settings.CurrentSelection(
                apiKey = store.keyFor(match.id),
                apiUrl = match.apiUrl,
                model = modelId,
                protocol = com.meapet.mobile.client.model.ProtocolKind.from(match.protocol),
                effort = effort,
            ))
            container.reloadClient()
            if (effortLevel == null) probeEffortIfNeeded(match.id, modelId) // 未显式给档位才探测
            _state.update {
                it.copy(
                    notice = "已切换模型：$modelId" + if (effortLevel != null) " · 档位 $effortLevel" else "",
                    explicitEffort = effectiveExplicit,
                )
            }
        }
    }

    /**
     * /rewind：从最近第 [fromLast] 条**提问**起整轮撤回——
     * 复用批量撤回（`ChatEvent.RecallMessages`）的「撤一句连带它的回复」判定，
     * 目标消息之前的历史一条不动。
     */
    private fun rewind(fromLast: Int) {
        val userMessages = _state.value.messages.filter { it.isUser }
        val target = userMessages.getOrNull(userMessages.size - fromLast)
        if (target == null) {
            _state.update { it.copy(notice = text(R.string.chat_rewind_not_enough_fmt, fromLast)) }
            return
        }
        val idx = _state.value.messages.indexOfFirst { it.id == target.id }
        val ids = _state.value.messages.drop(idx).map { it.id }
        // 删除现在可能要落到归档片上（那是挂锁的 suspend 路径），所以整段进协程；
        // 状态更新跟着调用走，不能留在外面——留外面会在落盘前就把气泡撤掉，
        // 失败时界面与盘上不一致
        viewModelScope.launch {
            chatService.recall(ids.toSet())
            _state.update { current ->
                current.copy(messages = current.messages.filterNot { it.id in ids })
            }
        }
    }

    /**
     * /context：估算当前上下文用量。
     * 客户端拿不到真实的 token 数（provider 不回传 usage），这里只给估算值——
     * 口径写明是估算：中文按 ~1.6 char/token + 系统提示固定开销，非精确会计。 */
    private fun showContextUsage() {
        val history = chatService.getContextHistory().filter { !it.isSystem && !it.failed }
        val tokens = com.meapet.mobile.chat.TokenEstimate.tokens(history)
        _state.update {
            it.copy(notice = text(R.string.chat_context_usage_fmt, history.size, tokens) +
                text(R.string.chat_context_usage_note))
        }
    }

    /**
     * /export：拉起 SAF 创建文档（无落点选择就不导，绝不静默写到应用私有目录）。
     * UI 观测到 [ChatUiState.exportRequest] 自增后发起 CreateDocument，
     * 用户选完落点经 [ChatEvent.Export] 回来真正写文件。
     */
    private fun requestConversationExport() {
        _state.update { it.copy(exportRequest = it.exportRequest + 1) }
    }

    /**
     * /diary：切到日记页（与菜单「日记」同开一页，不另做盖层）。
     * UI 观测到 [ChatUiState.diaryOpenRequest] 自增后置 currentPage = DIARY。
     */
    private fun openDiary() {
        _state.update { it.copy(diaryOpenRequest = it.diaryOpenRequest + 1) }
    }

    /** /affection：计数器自增 → UI 切到关系页（同 openDiary 口径）。 */
    private fun openAffection() {
        _state.update { it.copy(affectionOpenRequest = it.affectionOpenRequest + 1) }
    }

    /** /notes：计数器自增 → UI 切到记事本页（同 openDiary 口径；menu-to-widget-entry 补的入口）。 */
    private fun openNotes() {
        _state.update { it.copy(notesOpenRequest = it.notesOpenRequest + 1) }
    }

    /**
     * /quit：应用内退出，ROM 防误触 BUG 导致系统键不可依赖时的逃生通道（人 2026-11-19 立）。
     * 这里只发信号：VM 不碰 Activity/进程——停悬浮服务、结束 Activity 由 UI 层执行，
     * 进程级语义（要不要 exitProcess）留待真机反证实验裁定。
     */
    private fun requestExit() {
        _state.update { it.copy(exitRequest = it.exitRequest + 1) }
    }

    /** SAF 落点已选定：把会话导出文本（存储现解的当前版本信封）写入用户选的位置。 */
    private fun exportConversation(uri: android.net.Uri) {
        viewModelScope.launch {
            val text = try {
                container.conversationStore.exportText()
            } catch (e: com.meapet.mobile.security.KeyUnavailableException) {
                _state.update { it.copy(notice = text(R.string.chat_export_key_unavailable_fmt, e.message)) }
                return@launch
            }
            if (text == null) {
                _state.update { it.copy(notice = text(R.string.chat_export_nothing)) }
                return@launch
            }
            try {
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.encodeToByteArray())
                    } ?: error("打开导出目标失败")
                }
                _state.update {
                    it.copy(notice = text(R.string.chat_export_done_fmt, com.meapet.mobile.chat.ConversationShards.ACTIVE_NAME))
                }
            } catch (e: Exception) {
                _state.update { it.copy(notice = text(R.string.chat_export_failed_fmt, e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    private fun sendMessage(content: String) {
        val pendingAttachments = _state.value.pendingAttachments
        if (content.isBlank() && pendingAttachments.isEmpty()) return
        // 新的对话已经产生：清除前的快照不再代表当前会话，撤销会把新消息一起抹掉
        discardPendingUndo()

        // 斜杠命令**精确匹配**才算命令（用户 2026-11-05：是「/compact」，不是「*compact*」）。
        // 命令不是话：不发进模型、不入历史，只清掉输入框并执行。
        // 反过来，句子里出现命令名必须照常发出去——把它当命令吞掉会让人以为应用没听见；
        // 以 / 开头但不是已知命令（或 /rewind 参数非法）也当普通话发。
        val slash = dispatchSlashCommand(content)
        if (slash) {
            _state.update { it.copy(inputText = "") }
            return
        }

        // 关键词命中「你看*屏幕上」：即时读一次屏，读到就把这一句换成增强消息发出；
        // 读不到（黑名单/熄屏/未连接/空屏）按原句照常发——绝不谎称读了。
        // 本轮有主动附件时不走识屏增强：附件已经是用户给的画面，两条注入通道不叠。
        val isScreenTrigger = pendingAttachments.isEmpty() && ScreenKeywordTrigger.isTrigger(content)

        val userMessage = ChatMessage(role = ChatRole.user, content = content)
        // 乐观附件消息副本（attachment-input）：id 直接取 ref.id——与 ChatService 入史的
        // 附件消息同一个 id，reloadHistory 合并时认得出同一条（与文本乐观消息同一条规矩）。
        // turnId 挂本轮文本消息：失败标记与重试都按轮找它们。
        val optimisticAttachments = pendingAttachments.map { ref ->
            ChatMessage(
                role = ChatRole.user,
                content = ref.fileName,
                id = ref.id,
                turnId = userMessage.id,
                attachment = ref,
            )
        }
        val optimisticAttachmentIds = optimisticAttachments.mapTo(HashSet()) { it.id }
        // 新一代发送：旧协程即使迟到也不能再改本轮状态（llz 3adf7df）
        val generation = sendGeneration // inbox 排队：代次只在 clear 时自增，避免排队轮被误判为迟到

        // 首日只落一次（人 2026-11-08 裁「持久化首日，/clear 不重置」）：
        // 挂在真实用户消息入历史处——斜杠命令不是对话，不配定第一天。
        viewModelScope.launch {
            container.settingsManager.ensureFirstChatDate(System.currentTimeMillis())
        }
        _state.update {
            it.copy(
                messages = it.messages + userMessage + optimisticAttachments,
                pendingAttachments = emptyList(),
                isLoading = true,
                error = null,
                errorRetryTargetId = null,
                inputText = ""
            )
        }

        sendJob = viewModelScope.launch {
            // 传入乐观消息本身：入史与 UI 共用同一个 id，reloadHistory 合并时才认得出
            // 是同一条（各建一条会让同一句话有两个 id，一次 resume 就并列成两条）。
            val result = if (isScreenTrigger) {
                // 片 6′：路由在 ScreenAskFlow 里定（本地 / 整屏直发 / 识图模型出描述）。
                when (val outcome = container.screenAskFlow.askAndSend(userMessage, ask = content)) {
                    is ScreenAskOutcome.Replied -> {
                        if (outcome.fellBackLocal) {
                            _state.update { it.copy(notice = text(R.string.chat_screen_vision_fallback)) }
                        }
                        Result.success(outcome.userMessage to outcome.assistant)
                    }
                    // 没读成（黑名单/熄屏/自窗/空屏）：按原句照常发——绝不谎称读了
                    is ScreenAskOutcome.NotRead -> chatService.sendMessage(userMessage)
                    is ScreenAskOutcome.Failed -> Result.failure(outcome.error)
                }
            } else {
                chatService.sendMessage(userMessage, attachments = pendingAttachments)
            }
            result.fold(
                onSuccess = { (userMsg, assistantMsg) ->
                    // 被新发送/重试/清除顶替的旧协程：结果迟到，不回写（llz 3adf7df 代次保护）
                    if (sendGeneration != generation) return@fold
                    interruptedSendTurns -= userMessage.id
                    _state.update { current ->
                        // 原位替换乐观 user（不删后追加）——工具轮的中间正文已追加在它后面，
                        // 删后追加会把 user 甩到 fragment 之后，导致"我查一下"出现在提问前。
                        val idx = current.messages.indexOfFirst { it.id == userMessage.id }
                        val updatedMessages = if (idx >= 0) {
                            current.messages.toMutableList().apply {
                                set(idx, userMsg)
                                add(assistantMsg) // 最终回复追加末尾（fragment 留在 user 与它之间）
                            }.toList()
                        } else {
                            current.messages + listOf(userMsg, assistantMsg)
                        }
                        current.copy(
                            messages = updatedMessages,
                            isLoading = false
                        )
                    }
                    // 主界面语音（模型就绪且开关开启时才真正发声，否则静默跳过）
                    container.ttsManager.speak(assistantMsg, com.meapet.mobile.tts.TtsManager.Source.MAIN)
                },
                onFailure = { error ->
                    if (sendGeneration != generation) return@fold
                    if (userMessage.id in interruptedSendTurns) {
                        // 用户主动打断（cancel-interrupted-transcript）：干净中断——不标 failed、
                        // 不弹错误卡（人裁 2026-12-05）。半截气泡已由 onInterruptedAssistant 追加。
                        interruptedSendTurns -= userMessage.id
                        _state.update { it.copy(isLoading = false) }
                        return@fold
                    }
                    if (error is UnstoredChatInputException) unstoredRetryTurns += userMessage.id
                    _state.update { current ->
                        current.copy(
                            // 乐观副本就地标失败，与 ChatService 那边同一口径（它标 failed、不回滚）。
                            // 不标就会出现"屏幕上这句话看起来正常、重启后它带着未送达标记回来"
                            // 这种前后不一；标了才谈得上就地重试。
                            // 本轮乐观附件一起标（attachment-input 整轮口径）：话没送到，图也没送到。
                            messages = current.messages.map {
                                if (it.id == userMessage.id || it.id in optimisticAttachmentIds) {
                                    it.copy(failed = true)
                                } else it
                            },
                            isLoading = false,
                            error = error.message ?: text(R.string.chat_send_failed_hint),
                            errorRetryTargetId = userMessage.id,
                        )
                    }
                }
            )
        }
    }

    /** 错误卡只重试发生错误的轮次；/retry 仍显式重试当前最后一个用户输入。 */
    private fun retryLastMessage() {
        _state.value.errorRetryTargetId?.let(::retryMessageById)
    }

    private fun retryLatestInput() {
        _state.value.messages.lastOrNull { it.isUser }?.id?.let(::retryMessageById)
    }

    /** 附件气泡、错误卡、重新生成共享同一个轮次解析，不撤回任何后续轮次。 */
    private fun retryMessageById(id: String) {
        val state = _state.value
        if (state.isLoading) return
        val target = state.messages.firstOrNull { it.id == id } ?: return
        val selection = state.messages.selectRetryTurn(id)
        if (selection == null) {
            _state.update { it.copy(error = text(R.string.chat_retry_target_unavailable), errorRetryTargetId = null) }
            return
        }
        val unstored = selection.turnId in unstoredRetryTurns
        val originalIds = selection.members.mapTo(HashSet()) { it.id }
        discardPendingUndo()
        val generation = sendGeneration
        _state.update { it.copy(isLoading = true, error = null, errorRetryTargetId = null) }

        sendJob = viewModelScope.launch {
            val result = if (unstored) chatService.retryUnstoredMessage(target, selection.members)
            else chatService.retryMessage(target)
            result.fold(
                onSuccess = { (user, assistant) ->
                    if (sendGeneration != generation) return@fold
                    unstoredRetryTurns -= selection.turnId
                    val replacement = chatService.getDisplayHistory().filter { it.id == user.id || it.turnId == user.id || it.id == assistant.id }
                    val replacementIds = replacement.mapTo(HashSet()) { it.id }
                    _state.update { current ->
                        if (assistant.id !in replacementIds) current.copy(isLoading = false)
                        else current.copy(
                            messages = current.messages.filterNot { it.id in originalIds || it.id in replacementIds } + replacement,
                            isLoading = false,
                        )
                    }
                },
                onFailure = { error ->
                    if (sendGeneration != generation) return@fold
                    _state.update {
                        if (error is kotlinx.coroutines.CancellationException) it.copy(isLoading = false)
                        else it.copy(
                            isLoading = false,
                            error = error.message ?: text(R.string.chat_retry_failed),
                            errorRetryTargetId = id.takeUnless { error is RetryTargetUnavailableException },
                        )
                    }
                },
            )
        }
    }

    private fun regenerate(messageId: String) = retryMessageById(messageId)

    private fun recallMessages(ids: List<String>) {
        if (ids.isEmpty()) return
        val current = _state.value.messages
        val dropIds = ids.toMutableSet()
        ids.forEach { id ->
            val idx = current.indexOfFirst { it.id == id }
            if (idx >= 0 && current[idx].isUser) {
                var next = idx + 1
                while (next < current.size && current[next].isAssistant) {
                    dropIds += current[next].id
                    next++
                }
            }
        }
        viewModelScope.launch {
            chatService.recall(dropIds)
            _state.update { it.copy(messages = it.messages.filterNot { m -> m.id in dropIds }) }
        }
    }

    /**
     * 修改一条消息的正文：就地替换，不重发、不截断后面的对话。
     *
     * 旧版本叫"修改并重发"，会把这条之后的整段丢掉再问一次模型。用户 2026-11-05 明确否掉：
     * 改文本的动机是"这句写错了"，不是"再问一遍"——顺手重发会覆盖掉后面已经聊出来的内容，
     * 那是拿一次编辑换来一段丢失。想重问有「重新生成」那一格。
     */
    /**
     * 压缩当前对话上下文（/compact 与菜单里那行 compact 共用）。
     *
     * 与发送共用 isLoading：压缩期间界面显示"正在思考"是准确的——它确实在等一次模型返回。
     * 成功走 notice（一句就够，不弹窗），失败走 error（复用错误气泡的重试位）。
     */
    private fun compactContext() {
        _state.update { it.copy(isLoading = true, isCompacting = true, error = null, notice = null) }
        viewModelScope.launch {
            chatService.compactContext().fold(
                onSuccess = { outcome ->
                    _state.update { current ->
                        current.copy(
                            isLoading = false,
                            isCompacting = false,
                            // 历史是追加的（多了一条摘要，原文一条没少），界面按服务端为准重读一遍
                            messages = chatService.getDisplayHistory(),
                            // 历史刚变，旧用量不再代表当前上下文；下次发送重新回传
                            contextUsage = null,
                            notice = text(R.string.chat_compact_done_fmt, outcome.foldedCount, outcome.keptCount)
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isCompacting = false,
                            error = error.message ?: text(R.string.chat_compact_failed_hint)
                        )
                    }
                }
            )
        }
    }

    private fun editMessage(id: String, content: String) {
        if (content.isBlank()) return
        val target = _state.value.messages.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            if (!chatService.replaceContent(id, content)) return@launch
            _state.update { current ->
                current.copy(
                    messages = current.messages.map {
                        if (it.id == id) it.copy(content = content, failed = false) else it
                    },
                    // 改的是最新一条助手回复时，界面不该还挂着"正在思考"
                    notice = if (target.isUser) text(R.string.chat_edit_done_question)
                    else text(R.string.chat_edit_done_reply)
                )
            }
        }
    }

    private fun updateInput(text: String) {
        _state.update { it.copy(inputText = text) }
    }

    /**
     * 选择器回来的附件：落盘 → 进待发 chip 行（attachment-input）。
     * 白名单外 / 读取失败只报 notice——这颗 chip 不出现，不静默吞。
     *
     * 图片闸判在落盘之前（人裁 2026-12-03 修正）：入口照开，选回来的**这一颗**若是图片
     * 而当前模型不吃图片才拦；文本类附件不受该闸——text-only 模型收的正是文本。
     *
     * 闸判据已切统一识图模块（unified-vision-module 阶段 4，人裁「decide != CLOSED」）：
     * 当前模型可直发 → 放行；当前模型看不了但本机 VLM 在场且用户开了本地识图 → 放行（本机看）；
     * 谁都看不了 → 拦。目录「未知不拦」语义保留在 VisionCapability 的附件链里。
     */
    private fun addAttachment(uri: android.net.Uri) {
        val store = container.attachmentStore
        val allowImage = container.visionService
            .decide(com.meapet.mobile.vision.VisionSource.ATTACHMENT) !=
            com.meapet.mobile.vision.VisionDecision.CLOSED
        viewModelScope.launch {
            when (val ingest = store.ingest(uri, allowImage)) {
                is com.meapet.mobile.chat.AttachmentStore.Ingest.Accepted ->
                    // 新 chip 从前端进入（人裁）：把加号和已选文件往后挤
                    _state.update { it.copy(pendingAttachments = listOf(ingest.ref) + it.pendingAttachments) }
                is com.meapet.mobile.chat.AttachmentStore.Ingest.Unsupported ->
                    _state.update { it.copy(notice = text(R.string.chat_attach_unsupported_file)) }
                is com.meapet.mobile.chat.AttachmentStore.Ingest.ImageBlocked ->
                    _state.update { it.copy(notice = text(R.string.chat_attach_model_unsupported)) }
                is com.meapet.mobile.chat.AttachmentStore.Ingest.Failed ->
                    _state.update { it.copy(notice = text(R.string.chat_attach_failed)) }
            }
        }
    }

    /** 移除待发 chip（删的是待发状态，不是历史——发送前它还不是消息）。 */
    private fun removePendingAttachment(refId: String) {
        val removed = _state.value.pendingAttachments.firstOrNull { it.id == refId }
        _state.update { it.copy(pendingAttachments = it.pendingAttachments.filter { r -> r.id != refId }) }
        // chip 已不随任何消息发送，落盘文件就是孤儿——当场删掉
        if (removed != null) container.attachmentStore.deleteAttachments(listOf(removed))
    }

    private fun clearConversation() {
        // 清除也是一代新操作：旧协程的迟到分支不得再把状态改回非 IDLE
        sendGeneration++
        // 取消是异步的：必须等本 VM 的在途 turn 与共享 ChatService 的在途 turn
        // 都真正收尾（已展示片段提交/失败标记），再取快照、清库；否则旧轮收尾会
        // 晚于快照（撤销上下文缺片段）甚至晚于清库（旧内容又写回历史）。llz 3adf7df
        val inFlight = sendJob
        sendJob = null
        viewModelScope.launch {
            inFlight?.cancelAndJoin()
            chatService.cancelActiveTurnAndJoin()
            // 快照必须在清空之前取：撤销窗口内这是唯一的回滚依据
            val snapshot = chatService.snapshotForClear()
            chatService.clearHistory()
            _state.update {
                it.copy(
                    messages = emptyList(),
                    isLoading = false,
                    error = null,
                    inputText = "",
                    memoryContextInfo = text(R.string.chat_cleared),
                    contextUsage = null,
                    conversationEpoch = it.conversationEpoch + 1
                )
            }
            if (snapshot.messages.isNotEmpty()) {
                beginUndo(
                    ChatUndo.ClearConversation(
                        id = nextUndoId(),
                        deadlineMs = nextUndoDeadline(),
                        snapshot = snapshot
                    )
                )
            }
        }
    }

    // ── 小游戏对局（人裁 2026-11-09：组件点按 + /命令 两路入口）──────────

    /**
     * 引擎真值只在这份宿主里；StateFlow 只带 activeGame（渲染开关）与 gameTick（落子计数）。
     * 存档随每手落 DataStore（home 退 App/进程被杀，回来续战）；终局与重开即清档。
     */
    private var gameHost: com.meapet.mobile.game.GameHost? = null

    /** AI 应手循环进行中；玩家连点不得叠出第二个循环。 */
    private var gameAiPending = false

    /**
     * AI 应手循环在跑时玩家又落了一手（落子撞进应手后那段 450ms 收尾延迟里）。
     *
     * 旧实现直接 `return` 不记账，靠下一轮循环条件里的 `playAi()` 顺带补应——多数情况补得上，
     * 但 AI 连走封顶（飞行棋掷 6 后的 8 手）之后收工就是真丢手：局面停在「轮到 Mea」而再没有
     * 协程来应，头部停在「Mea 思考中…」，棋盘把每个点击吞掉，只剩悔棋/重开出得去。
     * 账目显式化之后欠手必补，封顶也就只封 AI 自己连走，不再连人的一手一起封掉。
     */
    private var gameAiQueued = false

    private val settingsManager get() = container.settingsManager

    fun gameHost(): com.meapet.mobile.game.GameHost? = gameHost

    private fun saveGame() {
        val host = gameHost ?: return
        val engineJson = host.stateJson()
        // 引擎快照是 JSON 文本，外层再包一层对象：state 按 JSON 字符串字面量编码
        val wrapped = kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.json.JsonObject.serializer(),
            kotlinx.serialization.json.JsonObject(mapOf(
                "type" to kotlinx.serialization.json.JsonPrimitive(host.type.name),
                "state" to kotlinx.serialization.json.JsonPrimitive(engineJson),
            ))
        )
        viewModelScope.launch { settingsManager.setGameState(wrapped) }
    }

    /** 用户可见文案统一走 Application 的资源（per-app locale 在 AppLocales 里已接好）。 */
    private fun text(res: Int, vararg args: Any?): String =
        if (args.isEmpty()) getApplication<Application>().getString(res)
        else getApplication<Application>().getString(res, *args)

    /** GameHost 的胜负文案要用 Context 取资源；宿主在 ViewModel 层构造，此处把 getString 塞进去。 */
    private fun newGameHost(
        type: com.meapet.mobile.game.GameType,
        goBoardSize: Int = settingsManager.getGoBoardSize(),
    ) = com.meapet.mobile.game.GameHost(
        type = type,
        resolveText = { res, args -> getApplication<Application>().getString(res, *args) },
        gomokuStyle = container.settingsManager.getGomokuStyle(),
        goBoardSize = goBoardSize,
    )

    private suspend fun restoreGame(): com.meapet.mobile.game.GameHost? {
        val raw = settingsManager.getGameState()
        if (raw.isBlank()) return null
        // 只信自产 JSON：type 走枚举名解析，state 交给引擎侧带 try 的读档
        val obj = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject
        }.getOrNull() ?: return null
        val typeName = obj["type"]?.jsonPrimitive?.content ?: return null
        val type = runCatching {
            com.meapet.mobile.game.GameType.valueOf(typeName.uppercase())
        }.getOrNull() ?: return null
        val stateRaw = obj["state"]?.jsonPrimitive?.content ?: return null
        val host = newGameHost(type)
        return if (host.restoreStateJson(stateRaw)) host else null
    }

    private fun openGame(type: com.meapet.mobile.game.GameType) {
        val host = gameHost?.takeIf { it.type == type }
            ?: newGameHost(type).also { gameHost = it }
        _state.update { it.copy(activeGame = type, gameTick = if (gameHost === host) it.gameTick else it.gameTick + 1) }
    }

    private fun closeGame() {
        _state.update { it.copy(activeGame = null) }
    }

    /**
     * 玩家落子后由 UI 调用：稍顿一拍再让 AI 应着（350ms 是「Mea 在想」的人味，不是技术需要）。
     * 飞行棋掷 6 后连走时 AI 要应好几手：一路应到轮到玩家或终局，否则「Mea 思考中…」会卡住。
     */
    fun gamePlayerMoved() {
        // 循环在跑 ≠ 局面不欠手：撞进收尾延迟的那一手要记账，由同一个循环补应。
        if (gameAiPending) {
            gameAiQueued = true
            return
        }
        val host = gameHost ?: return
        gameAiPending = true
        // 玩家这一手先涨一次 tick，让页面立刻换到真实口径：头部从「轮到你」变「Mea 思考中…」，
        // 选中格也清掉。不涨这一段，直到 AI 应手前的几百毫秒里页面压根不重组，标签停在
        // 「轮到你」而棋盘把点击全吞了——同一份报告的另一半症状。
        _state.update { it.copy(gameTick = it.gameTick + 1) }
        viewModelScope.launch {
            try {
                // AI 连走（飞行棋掷 6 后连走）每次只让它走一手，连走封顶 8 手防死循环。
                // 封顶只管 AI 自己连走，玩家欠手的补算不计入——每一手补算都是真人落子引出的，
                // 且每轮开头都有 350ms 一拍，不会空转。
                var aiPlies = 0
                while (gameHost === host) {
                    gameAiQueued = false
                    // #5 难度档位：思考延时（0快/1中250ms/2慢600ms），只影响等待感、不碰棋规
                    val pace = container.settingsManager.getGameAiPace()
                    kotlinx.coroutines.delay(350L + when (pace) { 0 -> 0L; 2 -> 600L; else -> 250L })
                    if (aiPlies < 8 && host.playAi()) {
                        aiPlies++
                        _state.update { it.copy(gameTick = it.gameTick + 1) }
                        saveGame()
                        kotlinx.coroutines.delay(450L)
                        continue
                    }
                    // 没得应 = 轮到玩家或已终局。但这一拍里玩家若又落了一手（[gameAiQueued]），
                    // 局面重新欠 Mea 一手，就此收工等于把它丢在「轮到 Mea」那一格里。
                    if (!gameAiQueued) break
                    aiPlies = 0
                }
                // 收尾刷新：循环若没有以 gameTick 收尾就结束（AI 虚着、悔棋把轮次退回玩家），
                // 盘面实际变了而外层 tick 不动，画布停在旧局面——人测就是「悔棋无效」。
                if (gameHost === host && !host.isOver()) {
                    _state.update { it.copy(gameTick = it.gameTick + 1) }
                    saveGame()
                }
            } finally {
                gameAiPending = false
                gameAiQueued = false
            }
        }
    }

    fun gameUndo() {
        if (gameHost?.undo() == true) {
            _state.update { it.copy(gameTick = it.gameTick + 1) }
            saveGame()
        }
    }

    fun gameResign() {
        gameHost?.resign()
        _state.update { it.copy(gameTick = it.gameTick + 1) }
        saveGame()
    }

    /**
     * 围棋虚着：与落子同一条链——虚着之后 Mea 也要应一手，
     * 否则盘面停在「轮到白方」而没人走，看着就是卡死。
     */
    fun gamePass() {
        if (gameHost?.pass() != true) return
        _state.update { it.copy(gameTick = it.gameTick + 1) }
        saveGame()
        gamePlayerMoved()
    }

    fun gameNew() {
        gameAiPending = false
        // 欠手记账一并清零：不清的话旧循环会照账再应一拍，替新一局的玩家走子。
        gameAiQueued = false
        gameHost?.restart()
        _state.update { it.copy(gameTick = it.gameTick + 1) }
        saveGame()
    }

    /**
     * 围棋路数切换（顶栏一键循环）：切换即重开本局，并用新路数落盘为后续对局的档位。
     *
     * 不复用 gameNew() 的 restart()——那是拿旧宿主构造时的路数重开，换档会落空；
     * 这里按新路数整个重建宿主。欠手记账与 AI 待应标志照 gameNew() 一并清零，
     * 否则旧循环会替新局走子。
     */
    fun gameSetGoBoardSize(size: Int) {
        if (gameHost?.type != com.meapet.mobile.game.GameType.GO) return
        val next = com.meapet.mobile.game.GoEngine.normalizeBoardSize(size)
        gameAiPending = false
        gameAiQueued = false
        gameHost = newGameHost(com.meapet.mobile.game.GameType.GO, goBoardSize = next)
        _state.update { it.copy(gameTick = it.gameTick + 1) }
        saveGame()
        viewModelScope.launch { settingsManager.setGoBoardSize(next) }
    }

    private fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    /**
     * 打断在途生成（cancel-interrupted-transcript，人裁 2026-12-05：Esc 键 / 点击转圈）。
     *
     * 服务侧 `interruptActiveTurn()` 负责落半截 interrupted 气泡（经 onInterruptedAssistant
     * 即时上屏）并取消当前 turn；这里登记被打断的轮 id——该轮对应的 sendJob 失败分支
     * 据此走"干净中断"：不标 failed、不弹错误卡（DSH agent.ts:454-463：取消不撤回 user）。
     */
    private fun interruptTurn() {
        // 服务侧登记并取消当前在途 turn，返回该轮 user 消息 id；无在途 turn 返回 null。
        // 不能用"列表里最后一条 user"——inbox 排队连发时最后那句可能还没轮到执行。
        val turnId = chatService.interruptActiveTurn() ?: return
        interruptedSendTurns += turnId
    }

    private fun dismissMemoryInfo() {
        _state.update { it.copy(memoryContextInfo = null) }
    }

    // ── 撤销窗口 ──────────────────────────────────────

    /**
     * 撤销最近一次破坏性操作（Snackbar 的「撤销」键）。
     *
     * 用 pendingUndo 里携带的快照回滚；回滚完成后立即清空 pendingUndo，
     * 让 UI 的撤销条随之消失。
     */
    fun undoPending() {
        val undo = _state.value.pendingUndo ?: return
        undoTimer?.cancel()
        undoTimer = null
        when (undo) {
            is ChatUndo.ClearConversation -> {
                chatService.restoreHistory(undo.snapshot)
                _state.update {
                    it.copy(
                        messages = undo.snapshot.messages,
                        contextUsage = null,
                        pendingUndo = null,
                        // 整份历史刚被恢复：重建列表状态，避免沿用清空后的空列表状态
                        conversationEpoch = it.conversationEpoch + 1
                    )
                }
            }
        }
    }

    /**
     * 丢弃未到期的撤销窗口（不做任何回滚）。
     *
     * 用于「同一份状态已被新的写入覆盖」的场景（发了新消息、删了单条记忆）：
     * 旧快照已不代表当前状态，此时撤销会把新内容一起抹掉。
     */
    private fun discardPendingUndo() {
        if (_state.value.pendingUndo == null) return
        undoTimer?.cancel()
        undoTimer = null
        _state.update { it.copy(pendingUndo = null) }
    }

    /** 登记一个撤销窗口：把快照放进状态，并起一个到期丢弃的定时器。 */
    private fun beginUndo(undo: ChatUndo) {
        undoTimer?.cancel()
        _state.update { it.copy(pendingUndo = undo) }
        undoTimer = viewModelScope.launch {
            // 用剩余时间而非窗口全长：被别的操作顶掉前若已过去一段时间，这里自然对齐
            delay((undo.deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            // 只结算自己这一代：期间可能已被更新的操作顶掉，
            // 那时槽里是别人的快照，不该由这条定时器关闭
            if (_state.value.pendingUndo?.id == undo.id) {
                undoTimer = null
                _state.update { it.copy(pendingUndo = null) }
            }
        }
    }

    private fun nextUndoId(): Long = ++undoSeq

    private fun nextUndoDeadline(): Long = SystemClock.elapsedRealtime() + undoWindow

    private fun dismissUpdateNotice() {
        _state.update { it.copy(updateNotice = null) }
    }

    /**
     * 调度系统气泡的延时移除，返回对应的 Job。
     * @param lifeMap 到期后从此 map 中摘掉对应条目
     * @param msgId 消息 ID
     * @param delayMs 距到期还有多少毫秒（≤0 表示立即到期）
     */
    private fun scheduleRemove(
        lifeMap: MutableMap<String, BubbleLife>,
        msgId: String,
        delayMs: Long
    ): Job = viewModelScope.launch {
        // 必须先让出一次再动 lifeMap：viewModelScope 用 Dispatchers.Main.immediate，
        // delay(0) 不会挂起，协程体会同步跑在调用方写回 lifeMap 之前，
        // 于是刚被摘掉的条目又被写回去，留下持有已完成 Job 的僵尸条目。
        if (delayMs > 0) kotlinx.coroutines.delay(delayMs.milliseconds) else yield()
        removeBubble(msgId)
        lifeMap.remove(msgId)
    }

    private fun removeBubble(msgId: String) {
        _state.update {
            it.copy(messages = it.messages.filterNot { m -> m.id == msgId })
        }
    }

    private companion object { const val TAG = "ChatViewModel" }
}
