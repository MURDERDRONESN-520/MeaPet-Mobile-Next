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

package com.meapet.mobile.chat

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * 会话历史管理器。
 *
 * ## 两层，不是一个列表
 * - **历史记录**（[messages]）：追加式，只有人的显式动作会减少它（多选删除/撤回/编辑重发）。
 *   上下文预算**无权删它**——这是本类原先最大的混淆：一份列表同时当"留多少"和"发多少"，
 *   于是超预算的旧消息被就地删掉并落盘，用户说过的话因为省 token 而蒸发。
 * - **上下文视图**（[contextWindow]）：从 [contextStart] 起的那一段，只决定发给模型什么，
 *   游标按批前进。游标是"发多少"的答案，不是"留多少"的判决。
 *
 * ## 职责
 * - 维护消息列表的添加、查询、清空；
 * - 为 API 请求组装消息列表（含 system prompt）；
 * - 消息变更后通过 [ConversationStore] 异步持久化（可选，游标一起落盘）。
 *
 * ## 低耦合
 * - 内存操作 + 可选的存储回调，不依赖其他业务模块；
 * - 但**确实关心消息角色**：system 消息不进 API 历史（[buildApiMessages] 自行重组 system 前缀），
 *   并提供 [lastUserMessage] / [lastAssistantMessage] 按角色查询。
 *
 * ## 线程安全
 * 启动时 [restore] 在 IO 线程执行，可能与发送链路并发访问，
 * 所有读写方法用 [lock] 串行化。
 *
 * @param contextTokenBudget 上下文窗口的 token 阈值。**单位是 token 不是条数**——
 *   照 DeepSeek Harness 的口径（`thresholdRatio` 那一套），条数在模型之间不可移植：
 *   35 条中文闲聊和 35 条带代码的问答根本不是一个体量。
 *   每轮现取：W 与 O 都是设置项，改完下一轮就生效，不等重启。
 * @param store 会话持久化存储（null = 纯内存，不落盘）
 */
class ConversationManager(
    private val contextTokenBudget: () -> Int = { DEFAULT_TOKEN_BUDGET },
    private val store: ConversationStore? = null
) {
    private val lock = Any()
    private val messages = mutableListOf<ChatMessage>()

    /** 上下文起点（[messages] 的下标）。持久化，且只前进不后退——除整体替换外。 */
    private var contextStart = 0

    /**
     * 压缩边界：`/compact` 那条摘要在历史里的 id。持久化。
     *
     * 它是游标的**下界**：摘要一旦落定就必须在上下文里，否则模型丢掉前情去续话。
     * 存 id 不存下标，因为多选删除会让下标平移；id 找不到时自然退化成"没有边界"。
     */
    private var compactSummaryId: String? = null

    /**
     * 显示锚点：这条**之后**的消息才出现在聊天列表里。见 `ConversationEnvelope.displayAfterId`。
     *
     * 它是"清除对话＝清屏"唯一的落点——锚点之前的历史既没被删、也仍然在上下文里
     * （上下文由 contextStart 与边界决定，与显示无关），只是不再出现在屏幕上。
     */
    private var displayAfterId: String? = null

    /** 边界在历史里的下标；没有边界（或摘要已被人删掉）就是 0。必须在持有 [lock] 时调用。 */
    private fun boundaryIndex(): Int = compactSummaryId?.let { id ->
        messages.indexOfFirst { it.id == id }
    }?.takeIf { it >= 0 } ?: 0

    /**
     * 整体替换的代号，每次 [replaceAll] 加一。
     *
     * UI 侧（ChatViewModel）持有的是消息**副本**，日常追加由它自己同步更新；
     * 只有整体替换（导入落地与失败回滚）是它看不见的外部改动，靠这个代号触发重读。
     */
    private val _snapshotRevision = MutableStateFlow(0L)
    val snapshotRevision: StateFlow<Long> = _snapshotRevision.asStateFlow()

    companion object {
        private const val TAG = "ConversationManager"

        /** 没接设置时的兜底阈值。量级相当于 32k 窗口扣掉输出与余量后的八成。 */
        const val DEFAULT_TOKEN_BUDGET = 8_000

        /** 超阈值后一次退到阈值的这个比例以下，换取随后许多轮的前缀稳定。 */
        const val RETAIN_OF_THRESHOLD = 0.5f
    }

    /** 当前消息数量。 */
    val size: Int get() = synchronized(lock) { messages.size }

    /** 添加一条消息。超预算时只推进上下文游标，历史不减。 */
    fun addMessage(message: ChatMessage) {
        synchronized(lock) {
            messages.add(message)
            advanceContextCursor()
            persistLocked()
        }
        // 只记角色与长度，对话内容不进 Logcat（隐私）
        Log.d(TAG, "Message added [${message.role}] (${message.content.length} chars, total: $size)")
    }

    /** 记一条请求快照（委托 store；非 Room 存储 no-op）。 */
    suspend fun recordRequestSnapshot(snapshot: RequestSnapshot) {
        store?.recordRequestSnapshot(snapshot)
    }

    /** 记一条请求尝试（对齐 DSH assistant/attempt，不进模型历史）。 */
    suspend fun recordRequestAttempt(
        turnId: String, outcome: String, statusCode: Int?, message: String?, elapsedMs: Long,
    ) {
        (store as? com.meapet.mobile.db.RoomConversationStore)?.recordRequestAttempt(
            turnId, outcome, statusCode, message, elapsedMs,
        )
    }

    /** 批量添加。 */
    fun addMessages(newMessages: List<ChatMessage>) {
        synchronized(lock) {
            messages.addAll(newMessages)
            advanceContextCursor()
            persistLocked()
        }
    }

    /**
     * 恢复持久化的会话历史（启动加载用）。
     *
     * 与 [addMessages] 的区别：插到已有消息**前面**（加载完成前可能已产生新对话），
     * 按 id 去重，且不触发回写（避免加载即覆盖）。
     *
     * 游标一起恢复：它是持久化状态的一部分，丢掉就等于下次启动把全量历史一次发给模型。
     * 前插的旧消息占据列表头部，所以文件里的游标**不需要平移**——它本来就指向那一段。
     * 恢复后再按当前预算收敛一次：配置调小过就要立即生效，而不是等下一条消息进来。
     */
    fun restore(persisted: ConversationEnvelope) {
        if (persisted.messages.isEmpty()) return
        synchronized(lock) {
            val existingIds = messages.map { it.id }.toSet()
            messages.addAll(0, persisted.messages.filter { it.id !in existingIds })
            // 合法空上下文游标 = 列表长度（/clear 后重启不要把清除前最后一条带回请求）。
            contextStart = persisted.contextStart.coerceIn(0, messages.size)
            compactSummaryId = persisted.compactSummaryId
            displayAfterId = persisted.displayAfterId
            advanceContextCursor()
            pruneOrphanToolMessagesLocked()
        }
        Log.i(TAG, "Restored ${persisted.messages.size} messages from disk (total: $size, contextStart=$contextStartPosition)")
    }

    /**
     * 清掉历史里"没有前置 assistant tool_calls"的孤立 tool 消息（tool-call-history-pairing）。
     *
     * 旧版本 ChatMessage 没存 assistant 的 tool_calls，只有 tool 消息落库；重建请求时
     * OpenAI 兼容端点因 tool 无配对报 400。存量 arguments 已不可复原（只在 SessionEvent
     * 裸 payload 里、事件投影会丢弃），人裁彻底清掉而非合成假参数。
     *
     * 判据：顺序扫描，"先 assistant 声明、后 tool 结果"且同一 callId 只认首条结果；
     * 旧数据 assistant 无 toolCalls → 全部 tool 被清。删后持久化一次，避免每轮重复扫。
     * 只扫活跃段——归档段消息不进请求（游标之后才发），不碰水位前数据。
     */
    private fun pruneOrphanToolMessagesLocked() {
        val declared = HashSet<Pair<String?, String>>()
        val orphanIds = HashSet<String>()
        for (msg in messages) {
            if (msg.role == ChatRole.assistant) {
                msg.toolCalls?.forEach { call -> declared.add((msg.turnId ?: msg.id) to call.id) }
            } else if (msg.isTool) {
                val key = (msg.turnId ?: msg.id) to msg.toolCallId.orEmpty()
                if (key !in declared) orphanIds.add(msg.id)
                else declared.remove(key) // 同一 callId 只认首条结果，重复的后续结果当孤儿
            }
        }
        if (orphanIds.isEmpty()) return
        // 游标/边界是**下标语义**：删消息必须同步平移，否则清屏后游标会越过新入史的提问
        // （真机实测：clear 后 contextStart=9，prune 删 1 条变 8 条但游标仍 9，
        //  重启后首轮请求只剩 tail 提醒、用户正文被跳过）。displayAfterId/compactSummaryId
        //  存的是 id，不受下标平移影响。
        val removedBeforeContext = messages.take(contextStart).count { it.id in orphanIds }
        val before = messages.size
        messages.removeAll { it.id in orphanIds }
        val removed = before - messages.size
        contextStart = (contextStart - removedBeforeContext).coerceIn(0, messages.size)
        persistLocked()
        Log.w(TAG, "Pruned $removed orphan tool message(s) with no preceding assistant tool_calls")
    }

    /** 获取所有消息（不可变快照）。这是**历史记录**，不是上下文视图，两者不要混用。 */
    fun getMessages(): List<ChatMessage> = synchronized(lock) { messages.toList() }

    /** 某条消息在**历史**里的下标；找不到返回 -1。压缩要按真实下标插摘要，不能按窗口内序号。 */
    fun indexOf(id: String): Int = synchronized(lock) { messages.indexOfFirst { it.id == id } }

    /**
     * 屏幕上的那段历史：锚点之后的一切。
     *
     * 与 [contextWindow] 是**两个独立的东西**——一个管人看见多少，一个管模型看见多少，
     * 谁也不该顺带改另一个。锚点指向的消息找不到时（已被归档或多选删除）退回"整片都显示"：
     * 宁可多看见几条，也不要看不见正在说的这句。
     */
    fun displayWindow(): List<ChatMessage> = synchronized(lock) {
        val anchor = displayAfterId
            ?: return@synchronized messages.toList()
        val idx = messages.indexOfFirst { it.id == anchor }
        if (idx < 0) messages.toList() else messages.drop(idx + 1)
    }

    /** 当前显示锚点（测试与诊断用）。 */
    val displayAnchorId: String? get() = synchronized(lock) { displayAfterId }

    /**
     * 归档段的时间段（月份），从新到旧。翻页进度由调用方自己握着，
     * 这里不记账——存储形态自会答「有哪些段」（片目录或库里的 period 列）。
     */
    fun archivedMonths(): List<java.time.YearMonth> = store?.archivedMonths() ?: emptyList()

    /** 这条消息在**当前历史列表**里吗。归档段不在——改写要走 store 的片内路径。 */
    fun ownsMessage(id: String): Boolean = synchronized(lock) { messages.any { it.id == id } }

    /** 读一片归档历史（只读，不并进内存列表，也不进上下文）。 */
    suspend fun loadShard(month: java.time.YearMonth): List<ChatMessage> =
        store?.loadArchived(month)?.messages ?: emptyList()

    /**
     * 翻阅用的**一池**归档历史：所有片按月份由旧到新拼起来，只读，不进上下文。
     *
     * 为什么一次读全而不是逐片读：一页要"至少 50 条且含两个提问起点"，而一片可能只有三条
     * ——按片取就永远满足不了下限，除非允许一页跨片。既然允许跨片，池子就是更简单的形状，
     * 还顺手把"翻完最后一片"和"这个月只有一条"这两件事分开处理掉了。
     */
    suspend fun loadArchivedPool(): List<ChatMessage> = withContext(Dispatchers.IO) {
        store?.loadArchivedPool() ?: emptyList()
    }

    /**
     * 时间窗取历史（素材采集逐日用）：内存活跃段（含未落盘的最新写）∪ 盘上段（归档+已落盘活跃），
     * 按 id 去重、按时间排。内存与盘的交集是已落盘的活跃段，去重合并才两头都不丢不重。
     */
    suspend fun messagesBetween(fromInclusive: Long, toExclusive: Long): List<ChatMessage> =
        withContext(Dispatchers.IO) {
            val memory = synchronized(lock) {
                messages.filter { it.timestamp >= fromInclusive && it.timestamp < toExclusive }
            }
            (memory + (store?.messagesBetween(fromInclusive, toExclusive) ?: emptyList()))
                .distinctBy { it.id }
                .sortedBy { it.timestamp }
        }

    /** 归档段的删除与改写（人已裁：归档行支持修改 + 多选删除）。 */
    suspend fun removeFromShards(ids: Set<String>): Int = store?.removeFromShards(ids) ?: 0

    /** 归档段整体清空（data-category-clear）。 */
    suspend fun clearArchivedShards(): Int = store?.clearArchivedShards() ?: 0

    /**
     * 清空会话诊断数据（data-category-clear：事件日志与请求快照随聊天一并归零，人裁 2026-12-04）。
     * 仅 Room 形态有这些表；JSON 形态不记事件日志，返回 0 即"无处可清"。
     */
    suspend fun clearSessionLogs(): Int =
        (store as? com.meapet.mobile.db.RoomConversationStore)?.clearAllSessionLogs() ?: 0

    suspend fun editInShard(id: String, content: String): Boolean = store?.editInShard(id, content) ?: false

    /**
     * 删除一条历史里的消息——**活动段与归档片都要能删**，所以归属判定在这里，
     * 不在调用方：让 UI/服务层各自猜某条 id 住在哪儿，迟早会猜出"点了没反应"。
     *
     * id 必须**先分类再动手**。活动段一旦先删掉，`ownsMessage` 对"刚被删的"和
     * "本来就在片里的"就都给 false，那时再分就会把活动段漏删、把归档段当活动段。
     */
    suspend fun removeEverywhere(ids: Set<String>): Int {
        if (ids.isEmpty()) return 0
        val archived = ids.filterNot { ownsMessage(it) }.toSet()
        val active = ids - archived
        var removed = if (active.isNotEmpty()) removeByIds(active) else 0
        if (archived.isNotEmpty()) removed += removeFromShards(archived)
        return removed
    }

    /** 改正文：同上，先判归属再落到对应的存储。 */
    suspend fun replaceContentEverywhere(id: String, content: String): Boolean =
        if (ownsMessage(id)) replaceContent(id, content) else editInShard(id, content)

    /** 当前压缩边界指向的摘要 id（测试与诊断用）。 */
    val compactBoundaryId: String? get() = synchronized(lock) { compactSummaryId }

    /**
     * 导入用：**整体替换**历史并回写。
     *
     * 与 [restore] 的区别是语义要求——导入是"以包内内容为准覆盖"，
     * restore 的前插去重会把旧消息留在窗口里，那不是导入。
     * 空列表是合法输入（清空会话）。替换后游标按当前预算重指，与日常追加同一口径。
     */
    fun replaceAll(
        newMessages: List<ChatMessage>,
        /** 清空撤销时还原的压缩摘要游标；null = 导入等场景按原语义清空边界。 */
        restoreCompactSummaryId: String? = null
    ) {
        synchronized(lock) {
            messages.clear()
            messages.addAll(newMessages)
            contextStart = 0
            // 导入以包内内容为准，本机原来的边界对新列表没有任何意义：
            // 那个 id 可能压根不在包里，留着它就是把游标钉死在一个不存在的记录上。
            // 清空撤销例外：快照里的游标就是这次清掉的那条摘要，必须一并还原。
            compactSummaryId = restoreCompactSummaryId?.takeIf { id ->
                newMessages.any { it.id == id }
            }
            displayAfterId = null
            advanceContextCursor()
            persistLocked()
        }
        _snapshotRevision.update { it + 1 }
        Log.i(TAG, "Replaced conversation with ${newMessages.size} messages (total: $size)")
    }

    /**
     * 获取用于 API 请求的消息列表（含 system prompt）。
     *
     * 消息按「是否每轮都变」分层，尽量让前缀在轮与轮之间保持一致，
     * 服务端的自动 prefix cache 才有可能命中：
     * ```
     * system  : systemPrompt + stableContext   ← 基本不变
     * 上下文窗口内的历史 ...                    ← 追加式增长，游标按批前进（见 advanceContextCursor）
     * user    : <system-reminder>tailContext</system-reminder>  ← 每轮都变，紧贴本轮提问之前
     * user    : 本轮提问
     * ```
     *
     * **尾部为什么不是 system 消息**：多数服务端只读开头的 system——严格模板（llama.cpp 的 Qwen
     * 模板）当场 500 `System message must be at the beginning`，宽松的则静默忽略。DeepSeek Harness
     * 的处理是给模型声明 `systemPromptUpdate: 'in-history'`，未声明的（含 DeepSeek 官方模型）一律
     * 把中途 system 包成 user 的 `<system-reminder>`。此处照此办理：既保住开头 system 的 prefix cache，
     * 又让尾部上下文真的被读到。
     *
     * @param systemPrompt 系统提示词
     * @param stableContext 轮与轮之间基本不变的上下文，拼进首条 system 消息
     * @param tailContext 每轮都变的上下文（时间、相关回忆、收尾提醒），
     *   作为 user 角色的 `<system-reminder>` 紧贴本轮提问之前；空则不生成该条
     * @param memoryOpsEchoTurns 最近多少条助手消息要把 [ChatMessage.memoryOpsBlock] 贴回正文
     *   （0 = 不贴）。仅影响发给模型的副本，不改动会话历史本身
     */
    fun buildApiMessages(
        systemPrompt: String,
        stableContext: String = "",
        tailContext: String = "",
        memoryOpsEchoTurns: Int = 0
    ): List<ChatMessage> = buildApiMessagesFromWindow(
        contextWindow(), systemPrompt, stableContext, tailContext, memoryOpsEchoTurns,
    )

    /** 重试候选只在请求视图里替换旧轮；失败/取消时磁盘历史不动（source-audit-fixes / MP-S01）。 */
    internal fun buildApiMessagesFromWindow(
        window: List<ChatMessage>,
        systemPrompt: String,
        stableContext: String = "",
        tailContext: String = "",
        memoryOpsEchoTurns: Int = 0,
    ): List<ChatMessage> {
        val systemContent = buildString {
            append(systemPrompt)
            if (stableContext.isNotBlank()) {
                append("\n\n$stableContext")
            }
        }

        // failed 的不进请求；旧 Room 库未保存 turnId 的附件消息不当独立 user 发（归属不可确认）。
        val recentMessages = window.filter {
            it.role != ChatRole.system && !it.failed && (it.attachment == null || !it.turnId.isNullOrBlank())
        }

        val body = echoMemoryOps(recentMessages, memoryOpsEchoTurns).toMutableList()
        if (tailContext.isNotBlank()) {
            when (DEFAULT_TAIL_MODE) {
                TailMode.MERGE_USER -> {
                    // 并入最后一条 user（llz TailMode 默认）：tail 每轮重新生成、不写历史，
                    // 只改发出去的副本；它之前的前缀保持稳定，服务端缓存能命中。
                    val lastUser = body.indexOfLast { it.role == ChatRole.user }
                    if (lastUser >= 0) {
                        body[lastUser] = body[lastUser].copy(
                            content = body[lastUser].content + "\n\n" + systemReminder(tailContext)
                        )
                    } else {
                        body.add(ChatMessage(role = ChatRole.user, content = systemReminder(tailContext)))
                    }
                }
                TailMode.SEPARATE_USER -> {
                    // 备用：独立 user 消息（严格交替模板可能报错），仅确认端点接受时启用
                    val reminder = ChatMessage(role = ChatRole.user, content = systemReminder(tailContext))
                    val lastUser = body.indexOfLast { it.role == ChatRole.user }
                    if (lastUser >= 0) body.add(lastUser, reminder) else body.add(reminder)
                }
            }
        }
        return buildList {
            add(ChatMessage(role = ChatRole.system, content = systemContent))
            addAll(body)
        }
    }

    /**
     * 中途 system 的安全写法（照 DeepSeek Harness 对不支持 `in-history` 模型的降级）：
     * 包成 user 角色的 `<system-reminder>`。正文里的闭合标签要转义，防尾部内容提前闭合它。
     */
    private fun systemReminder(text: String): String =
        "<system-reminder>\n" +
            text.replace("</system-reminder>", "<\\/system-reminder>") +
            "\n</system-reminder>"

    /**
     * 清空**上下文**：游标推到末尾，历史一条不动。
     *
     * 这个方法的名字来自旧实现，那时"清空会话"确实是删除——因为窗口就是历史。
     * 分层之后它只剩"让模型不再带着旧消息"这一件事；要真删历史，走 [removeByIds]（多选删除）。
     * 名字与行为不一致是这里最容易骗过后来人的一点，所以留着名字、改掉行为、写下这段话；
     * 改名（clearContext）留到调用侧一起收，不在本次偷偷扩散。
     */
    fun clear() {
        synchronized(lock) {
            contextStart = messages.size
            // 边界一并摘掉，否则 advanceContextCursor 的下界会把摘要又拽回窗口里，
            // "清屏"就变成"还带着前情"
            compactSummaryId = null
            // 显示锚点推到最新一条：屏幕上立刻什么都不剩，之后新说的照常出现。
            // 这一步只动显示——历史与上下文各自另有归属。
            displayAfterId = messages.lastOrNull()?.id
            persistLocked()
        }
        Log.i(TAG, "Context cleared (history of ${messages.size} messages kept)")
    }

    /** 按 id 移除消息。@return 是否有消息被移除 */
    /**
     * 原子提交一次重试：仅当原轮未被并发改动（revision + 显示锚点 + 原消息序列逐字相符）时，
     * 用 replacement 替换原轮（source-audit-fixes / MP-S01）。任何一项漂移都不动历史，
     * 调用方据此保留原轮、提示重试失败，而不是把成功轮标成 failed。
     */
    internal fun commitRetry(
        original: List<ChatMessage>,
        replacement: List<ChatMessage>,
        revision: Long,
        displayAnchor: String?,
    ): Boolean = synchronized(lock) {
        if (snapshotRevision.value != revision || displayAfterId != displayAnchor) return@synchronized false
        val originalIds = original.mapTo(HashSet()) { it.id }
        if (messages.filter { it.id in originalIds } != original) return@synchronized false
        val replacementIds = replacement.mapTo(HashSet()) { it.id }
        if (replacementIds.size != replacement.size || messages.any { it.id !in originalIds && it.id in replacementIds }) {
            return@synchronized false
        }
        val removedBeforeContext = messages.take(contextStart).count { it.id in originalIds }
        messages.removeAll { it.id in originalIds }
        contextStart = (contextStart - removedBeforeContext).coerceIn(0, messages.size)
        messages.addAll(replacement)
        advanceContextCursor()
        persistLocked()
        true
    }

    fun removeMessage(id: String): Boolean = synchronized(lock) {
        val removed = messages.removeAll { it.id == id }
        if (removed) persistLocked()
        removed
    }

    /**
     * 批量撤回：一次移除多条。@return 实际移除的条数。
     *
     * 与逐条 [removeMessage] 的区别只在落盘次数——撤回 20 条不该写 20 次盘。
     */
    fun removeByIds(ids: Set<String>): Int = synchronized(lock) {
        val before = messages.size
        messages.removeAll { it.id in ids }
        val removed = before - messages.size
        if (removed > 0) persistLocked()
        removed
    }

    /**
     * 把一条已入史的消息标成发送失败（同 id 就地替换，不产生副本）。
     *
     * 这一手取代原来的「失败即回滚」。回滚把用户自己那句话一起抹了：UI 上因为还留着
     * 乐观副本而看不出异常，重启后那句话就没了——用户读到的就是"聊天记录不会保存"
     * （2026-11-05 报，最严重那一格）。标失败既保住这句话，又不让它进下一轮上下文
     * （见 [buildApiMessages]），回滚原本想挡的幽灵消息污染并没有因此回来。
     */
    fun markFailed(id: String): Boolean = synchronized(lock) {
        val idx = messages.indexOfLast { it.id == id }
        if (idx < 0) false
        else {
            // 整轮排除（attachment-input 裁决）：这条没送达，**同轮附件也没送达**——
            // 只标文本的话，failed 文本被 buildApiMessages 排除后，同轮附件会孤成 user 消息
            // 触发连续 user（alternation），而且附件也没资格冒充送达过。
            // turnId 口径同 retryMessage：文本 user 消息自身不写 turnId（它自己就是轮的锚点，
            // 附件消息的 turnId = 它的 id），所以回退到 id 才能命中原轮。
            val turnId = messages[idx].turnId ?: messages[idx].id
            for (i in messages.indices) {
                val m = messages[i]
                val sameTurnAttachment = turnId != null && m.turnId == turnId && m.attachment != null
                if ((m.id == id || sameTurnAttachment) && !m.failed) {
                    messages[i] = m.copy(failed = true)
                }
            }
            persistLocked()
            true
        }
    }

    /**
     * 登记一次压缩：把摘要**插进历史**、把边界推到它那里，原文一条不动。
     *
     * 前身是 `replaceAll(listOf(summary) + kept)`——那一步把被压缩的原文从历史里抹掉了，
     * 于是"压缩上下文"顺带获得了销毁记录的权力，才需要额外写一份"可回退副本"去补救。
     * 分层之后副本是多余的：原文本来就在盘上，摘要只是插在它后面的又一条记录。
     *
     * 插入位置是 [at]（被收拢那段的末尾之后），不是列表尾部——这样人在列表里从上往下
     * 看到的就是三段：被压缩的原文 → 摘要（默认折叠）→ 仍在上下文里的原文。
     */
    fun compact(summary: ChatMessage, at: Int) {
        synchronized(lock) {
            val index = at.coerceIn(0, messages.size)
            messages.add(index, summary)
            compactSummaryId = summary.id
            contextStart = index
            persistLocked()
            Log.i(TAG, "Context compacted at $index (history kept: ${messages.size}, boundary=${summary.id.take(8)})")
        }
    }

    /** 就地改写正文（修改重发用）；失败标记一并清掉，否则改完还挂着"未送达"。 */
    fun replaceContent(id: String, content: String): Boolean = synchronized(lock) {
        val idx = messages.indexOfLast { it.id == id }
        if (idx < 0) false
        else {
            messages[idx] = messages[idx].copy(content = content, failed = false)
            persistLocked()
            true
        }
    }

    /**
     * 截断：移除 [id] 那条**之后**的所有消息。@return 移除条数。
     *
     * 修改重发的前提——旧提问的后半段对话（含旧回复）与新文本矛盾，留着等于让模型
     * 同时看到两个版本的后续。
     */
    fun removeAfter(id: String): Int = synchronized(lock) {
        val idx = messages.indexOfLast { it.id == id }
        if (idx < 0) 0 else {
            val removed = messages.size - (idx + 1)
            if (removed > 0) {
                messages.subList(idx + 1, messages.size).clear()
                persistLocked()
            }
            removed
        }
    }

    /** 获取最后一条 user 消息（不含 assistant / system）。 */
    fun lastUserMessage(): ChatMessage? = synchronized(lock) {
        messages.lastOrNull { it.role == ChatRole.user }
    }

    /** 获取最后一条助手消息。 */
    fun lastAssistantMessage(): ChatMessage? = synchronized(lock) {
        messages.lastOrNull { it.role == ChatRole.assistant }
    }

    // ── 内部 ──────────────────────────────────────────

    /**
     * 把最近 [turns] 条助手消息的 [ChatMessage.memoryOpsBlock] 贴回正文，
     * 让模型在历史里能看到自己写过的协议块正例。
     *
     * 只回贴**真实**存过的块；没有块的轮次保持原样，不注入合成 few-shot。
     * 只影响发给模型的副本，不改动会话历史本身。
     */
    private fun echoMemoryOps(msgs: List<ChatMessage>, turns: Int): List<ChatMessage> {
        if (turns <= 0) return msgs

        val echoIds = msgs.asReversed()
            .filter { it.role == ChatRole.assistant && !it.memoryOpsBlock.isNullOrBlank() }
            .take(turns)
            .mapTo(mutableSetOf()) { it.id }

        if (echoIds.isEmpty()) return msgs

        return msgs.map { msg ->
            if (msg.id in echoIds) msg.copy(content = "${msg.content}\n\n${msg.memoryOpsBlock}") else msg
        }
    }

    /** 必须在持有 [lock] 时调用。消息、游标、边界必须同帧落盘。 */
    private fun persistLocked() {
        store?.persistAsync(envelopeLocked())
    }

    /**
     * 当前会话的信封快照（消息 + 游标 + 边界）。落盘走它，测试也读它——
     * 两边共用同一个构造点，才不会出现"测试自己拼一份、实现另拼一份"的假通过。
     */
    fun snapshotEnvelope(): ConversationEnvelope = synchronized(lock) { envelopeLocked() }

    /**
     * 同步落盘当前会话快照，直到写完才返回。
     *
     * [persistAsync] 是 conflate 合并写队列，进程被系统回收时排队中的最新快照
     * 可能来不及落盘。在 `onStop` 等「即将进后台或被杀」的时机调用本方法补一次
     * 确定性落盘。纯内存无 store 时为 no-op。
     */
    suspend fun flush() {
        val envelope = synchronized(lock) { envelopeLocked() }
        store?.persist(envelope)
    }

    private fun envelopeLocked() = ConversationEnvelope(
        contextStart = contextStart,
        compactSummaryId = compactSummaryId,
        displayAfterId = displayAfterId,
        messages = messages.toList(),
    )

    /**
     * 必须在持有 [lock] 时调用。**只动游标，不动历史**——
     * 这个方法的前身叫 `trimWindow`，它就地删消息并落盘，
     * 于是"发给模型多少"这件事获得了销毁用户历史的权力。
     *
     * 三条规则，前两条是官方口径、第三条是照官方读出来的本仓真 bug：
     * 1. **不超阈值就不动**。每轮都挪游标的话前缀每轮都变，服务端自动 prefix cache 全程不命中。
     * 2. **超了就一次退到 retain 以下**（阈值的 [RETAIN_OF_THRESHOLD]），不是刚好退进阈值——
     *    刚好退进去等于下一轮又超、又退，前缀照样每轮漂。
     *    这里没照抄官方的 0.16：那是**压缩后**在百万 token 窗口上的留量，
     *    搬到本仓 32k 的默认 W 上会把窗口砍到约 4k token，太狠。
     *    0.5 是本仓自己定的回填系数，别在注释里假装它是官方数。
     * 3. **落点必须是提问起点**。原先按固定条数前进（`contextStart += 8`），
     *    会把一条提问和它的回复切开，模型收到一句没有提问的孤儿回答。
     *    官方有"成对绝不拆开"这条不变量（`region.ts:143-147`），本仓原来没有。
     */
    private fun advanceContextCursor() {
        if (messages.isEmpty()) {
            contextStart = 0
            return
        }
        // 摘要永远在窗口里：游标可以越过它后面的原文，但不能越过它本身，
        // 否则模型丢掉前情去续话，而"续不上话"正是压缩最不该引入的退化
        val floor = boundaryIndex()
        if (contextStart < floor) contextStart = floor

        val threshold = contextTokenBudget().coerceAtLeast(1)
        // 没超阈值就一个字节都不动：这条是前缀稳定的全部来源
        if (windowTokens(contextStart) <= threshold) return

        val retain = (threshold * RETAIN_OF_THRESHOLD).toInt().coerceAtLeast(1)
        // 从尾部往前累加，取"累计量仍在 retain 内"的最靠前的提问起点。
        // 保底是最近一轮的起点：预算再小也不把当前这一轮切掉，否则模型看不见要回答的话。
        var candidate = lastTurnStart(floor)
        var acc = 0
        var i = messages.size - 1
        while (i >= floor) {
            acc += TokenEstimate.tokens(messages[i])
            if (acc > retain) break
            if (isTurnStart(i)) candidate = i
            i--
        }
        contextStart = candidate.coerceIn(floor, (messages.size - 1).coerceAtLeast(floor))
    }

    /** 提问起点。注入的识屏消息也算——它在 API 里就是一个 user 轮。 */
    private fun isTurnStart(index: Int): Boolean = messages.getOrNull(index)?.role == ChatRole.user

    /** 最近一轮的起点；整段没有 user 消息时退回下界——宁可少切，也别把窗口切成空。 */
    private fun lastTurnStart(floor: Int): Int {
        for (i in messages.indices.reversed()) if (i >= floor && isTurnStart(i)) return i
        return floor
    }

    /**
     * 从 [index] 到末尾的估算 token 数。
     *
     * 不缓存后缀和：窗口本身被阈值界定住，从游标往后加一遍就是 O(窗口)，
     * 而缓存要靠"每处改动都记得置脏"才正确——那种约定漏一处就是拿旧数字做预算决定。
     * 少一个可变状态比省一次遍历值钱。
     */
    private fun windowTokens(index: Int): Int {
        if (index >= messages.size) return 0
        var total = 0
        for (i in index until messages.size) total += TokenEstimate.tokens(messages[i])
        return total
    }

    /**
     * 上下文视图：游标到末尾的那一段。**只读**，它不是历史的一个副本视图，
     * 而是"发什么给模型"的唯一答案。
     */
    fun contextWindow(): List<ChatMessage> = synchronized(lock) {
        if (messages.isEmpty()) return emptyList()
        messages.subList(contextStart.coerceIn(0, messages.size), messages.size).toList()
    }

    /** 上下文起点，供持久化与测试观察。 */
    val contextStartPosition: Int get() = synchronized(lock) { contextStart }
}
