package com.meapet.mobile.chat

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 会话历史管理器。
 *
 * ## 职责
 * - 维护消息列表的添加、查询、清空；
 * - 实现滑动窗口：超出 [maxSize] 时丢弃最早的非 system 消息；
 * - 为 API 请求组装消息列表（含 system prompt）；
 * - 消息变更后通过 [ConversationStore] 异步持久化（可选）。
 *
 * ## 低耦合
 * - 内存操作 + 可选的存储回调，不依赖其他业务模块；
 * - 但**确实关心消息角色**：system 消息不参与窗口裁剪（见 [trimWindow]）、
 *   也不进 API 历史（[buildApiMessages] 自行重组 system 前缀），
 *   并提供 [lastUserMessage] / [lastAssistantMessage] 按角色查询。
 *
 * ## 线程安全
 * 启动时 [restore] 在 IO 线程执行，可能与发送链路并发访问，
 * 所有读写方法用 [lock] 串行化。
 *
 * @param maxSize 最大保留消息数
 * @param trimBatch 超限时一次裁掉的条数（见 [trimWindow]）
 * @param store 会话持久化存储（null = 纯内存，不落盘）
 */
class ConversationManager(
    private val maxSize: Int = 50,
    private val trimBatch: Int = 1,
    private val store: ConversationStore? = null
) {
    private val lock = Any()
    private val messages = mutableListOf<ChatMessage>()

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
    }

    /** 当前消息数量。 */
    val size: Int get() = synchronized(lock) { messages.size }

    /** 添加一条消息。自动触发窗口裁剪。 */
    fun addMessage(message: ChatMessage) {
        synchronized(lock) {
            messages.add(message)
            trimWindow()
            persistLocked()
        }
        // 只记角色与长度，对话内容不进 Logcat（隐私）
        Log.d(TAG, "Message added [${message.role}] (${message.content.length} chars, total: $size)")
    }

    /** 批量添加。 */
    fun addMessages(newMessages: List<ChatMessage>) {
        synchronized(lock) {
            messages.addAll(newMessages)
            trimWindow()
            persistLocked()
        }
    }

    /**
     * 恢复持久化的会话历史（启动加载用）。
     *
     * 与 [addMessages] 的区别：插到已有消息**前面**（加载完成前可能已产生新对话），
     * 按 id 去重，且不触发回写（避免加载即覆盖）。
     */
    fun restore(persisted: List<ChatMessage>) {
        if (persisted.isEmpty()) return
        synchronized(lock) {
            val existingIds = messages.map { it.id }.toSet()
            messages.addAll(0, persisted.filter { it.id !in existingIds })
            trimWindow()
        }
        Log.i(TAG, "Restored ${persisted.size} messages from disk (total: $size)")
    }

    /** 获取所有消息（不可变快照）。 */
    fun getMessages(): List<ChatMessage> = synchronized(lock) { messages.toList() }

    /**
     * 导入用：**整体替换**当前窗口并回写。
     *
     * 与 [restore] 的区别是语义要求——导入是"以包内内容为准覆盖"，
     * restore 的前插去重会把旧消息留在窗口里，那不是导入。
     * 空列表是合法输入（清空会话）；替换后照常裁剪窗口，与日常追加同一口径。
     */
    fun replaceAll(newMessages: List<ChatMessage>) {
        synchronized(lock) {
            messages.clear()
            messages.addAll(newMessages)
            trimWindow()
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
     * 历史消息 ...                              ← 追加式增长（裁剪见 trimWindow）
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
     * @param maxMessages 最大消息数（滑动窗口，从末尾取）
     * @param memoryOpsEchoTurns 最近多少条助手消息要把 [ChatMessage.memoryOpsBlock] 贴回正文
     *   （0 = 不贴）。仅影响发给模型的副本，不改动会话历史本身
     */
    fun buildApiMessages(
        systemPrompt: String,
        stableContext: String = "",
        tailContext: String = "",
        maxMessages: Int = 30,
        memoryOpsEchoTurns: Int = 0
    ): List<ChatMessage> {
        val systemContent = buildString {
            append(systemPrompt)
            if (stableContext.isNotBlank()) {
                append("\n\n$stableContext")
            }
        }

        val recentMessages = synchronized(lock) {
            // failed 的那条留在历史里给用户看，但**不进请求**：没送达过的话不能冒充送达过，
            // 否则下一轮模型会去"回答"一句它从没收到的提问（旧实现靠回滚挡这个，代价是用户的话蒸发）。
            messages.filter { it.role != ChatRole.system && !it.failed }.takeLast(maxMessages)
        }

        val body = echoMemoryOps(recentMessages, memoryOpsEchoTurns).toMutableList()
        if (tailContext.isNotBlank()) {
            // 紧贴本轮提问之前：尾部是"时间/回忆"这类背景，放提问之后会让模型把它当成要回答的话。
            val reminder = ChatMessage(role = ChatRole.user, content = systemReminder(tailContext))
            val lastUser = body.indexOfLast { it.role == ChatRole.user }
            if (lastUser >= 0) body.add(lastUser, reminder) else body.add(reminder)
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

    /** 清除所有消息。 */
    fun clear() {
        synchronized(lock) {
            messages.clear()
            persistLocked()
        }
        Log.i(TAG, "Conversation cleared")
    }

    /** 按 id 移除消息。@return 是否有消息被移除 */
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
            messages[idx] = messages[idx].copy(failed = true)
            persistLocked()
            true
        }
    }

    /**
     * 为 /compact 留一份可回退副本：把即将被摘要替换掉的那段原文交给存储器落盘。
     *
     * @return 文件名（要说给用户看）；没接存储器或写失败时 null
     */
    suspend fun writeCompactCopy(snapshot: List<ChatMessage>, stamp: String): String? =
        store?.writeCompactCopy(snapshot, stamp)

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

    /** 必须在持有 [lock] 时调用。 */
    private fun persistLocked() {
        store?.persistAsync(messages.toList())
    }

    /**
     * 必须在持有 [lock] 时调用。
     *
     * 超限时一次裁掉 [trimBatch] 条而非刚好一条：逐条裁剪会让每轮请求的消息前缀
     * 都往后挪一格，服务端的自动 prefix cache 全程无法命中。批量裁一次，
     * 之后的 [trimBatch] 轮前缀完全相同。代价是有效窗口在 maxSize-trimBatch..maxSize 间浮动。
     */
    private fun trimWindow() {
        if (messages.size <= maxSize) return
        val systemCount = messages.count { it.role == ChatRole.system }
        val nonSystemCount = messages.size - systemCount
        val budget = (maxSize - systemCount - trimBatch).coerceAtLeast(1)
        val excess = nonSystemCount - budget
        if (excess > 0) {
            // 就地从头部逐条裁掉最旧的 excess 条非 system 消息。
            // 不能用「system 提前 + 尾部拼接」重建：会把 system 消息整体挪到最前，
            // 打乱与 user/assistant 的原始交错顺序。
            var toRemove = excess
            val iterator = messages.iterator()
            while (toRemove > 0 && iterator.hasNext()) {
                if (iterator.next().role != ChatRole.system) {
                    iterator.remove()
                    toRemove--
                }
            }
            Log.d(TAG, "Window trimmed: removed $excess messages (batch=$trimBatch)")
        }
    }
}
