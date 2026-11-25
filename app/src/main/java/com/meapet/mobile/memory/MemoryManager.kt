package com.meapet.mobile.memory

import android.util.Log
import com.meapet.mobile.config.AppConfig
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 记忆管理器——记忆系统的高层入口。
 *
 * ## 职责
 * - 对外暴露记忆系统功能（ChatService、ViewModel 等调用方仅需与此类交互）；
 * - 编排 [MemoryService] 与 [MemoryStore] 的调用顺序；
 * - 构建注入 system prompt 的记忆上下文（含 [MemoryOpsProtocol] 协议说明）。
 *
 * 记忆该不该记、记什么，主要由大模型在回复中通过 [MemoryOpsProtocol] 自己声明；
 * 本类负责把声明的操作转交给 [MemoryService] 落库，以及按设置的轮次触发摘要。
 * 人工新增/修改（[addMemory]、[updateMemory]）不经模型，直接走 [MemoryStore.save]。
 *
 * ## 用法示例
 * ```kotlin
 * val memoryManager = MemoryManager(memoryService, memoryStore, settingsManager, config)
 *
 * // 对话后调用（ops 来自 MemoryOpsProtocol.extract）
 * memoryManager.onExchangeComplete(ops)
 *
 * // 注入上下文
 * val context = memoryManager.buildContext("用户问了我的名字")
 * ```
 *
 * @param service 记忆业务服务
 * @param repository 记忆存储器
 * @param settingsManager 设置管理器（读取记忆开关、摘要轮次）
 * @param language 当前 AI 语种（i18n L4-D，#176）：协议说明、段头与类型标签随它三语化。
 *   每次 `buildContext` 现取——语言切了下一轮就换，不缓存。
 * @param config 应用配置（读取相关回忆注入条数上限）
 */
class MemoryManager(
    private val service: MemoryService,
    private val repository: MemoryStore,
    private val settingsManager: SettingsManager,
    /** 当前 AI 语种（i18n L4-D，#176）：每轮现取，人设/协议/记忆同语种。 */
    private val language: () -> AiLanguage = { AiLanguage.ZH },
    private val config: AppConfig = AppConfig.DEFAULT
) {
    companion object {
        private const val TAG = "MemoryManager"
    }

    private val stateMutex = Mutex()

    /**
     * 最近一次工具 turn 删除条目的墓碑快照（UI 撤销用）。
     * 只留本 turn 删除、且删除前已在库里的条目；同 turn 内新建又删除的没有墓碑。
     */
    @Volatile
    private var recentToolDeletions: List<MemoryItem> = emptyList()

    // ── 工具模式接口（底座，供 tool-mode 接；不改现有 getRelevant 路径）──

    /**
     * 提交一个 turn 内工具产生的记忆变更（暂存后一次性落库）。
     * 由工具循环在整个 turn 成功后调用；失败/取消直接丢弃，不调用本方法。
     */
    suspend fun applyToolChanges(changes: com.meapet.mobile.memory.tools.PendingMemoryChanges) {
        if (changes.isEmpty) return
        repository.applyChanges(changes.upserts, changes.deletes)
        recentToolDeletions = changes.deletedItems
        Log.i(
            TAG,
            "Applied tool memory changes: ${changes.upserts.size} upsert, " +
                "${changes.deletes.size} delete (${changes.deletedItems.size} tombstone(s))"
        )
    }

    /** 取出并清空最近一次工具 turn 删除条目的墓碑快照（UI 撤销用）。 */
    fun takeRecentToolDeletions(): List<MemoryItem> {
        val tombstones = recentToolDeletions
        recentToolDeletions = emptyList()
        return tombstones
    }

    /** 新一轮开始前清掉上一轮的墓碑，避免把旧 turn 的删除当成新 turn 的撤销项。 */
    fun clearRecentToolDeletions() {
        recentToolDeletions = emptyList()
    }

    // ── 对外 API ──────────────────────────────────────

    /**
     * 在一次对话交换完成后调用。
     *
     * 轮数计数落在 DataStore 里（[SettingsManager.getExchangeCount]）而非内存：
     * 一次会话往往聊不满默认的 10 轮，计数器若随进程归零，摘要就永远不会触发。
     *
     * @param ops 模型本轮回复中声明的记忆操作（由 [MemoryOpsProtocol.extract] 解析得到）
     */
    suspend fun onExchangeComplete(ops: List<MemoryOpsProtocol.MemoryOp>) {
        // 记忆总开关关闭时不落库、不触发摘要
        if (!isMemoryEnabled()) {
            Log.i(TAG, "onExchangeComplete skipped: 记忆开关已关闭（设置页「启用记忆」）")
            return
        }

        Log.d(TAG, "onExchangeComplete: ${ops.size} op(s) to apply")
        if (ops.isNotEmpty()) {
            service.applyOps(ops)
        }

        val interval = settingsManager.getSummaryInterval().coerceAtLeast(1)
        // 计数改为「攒够 interval 就清零重来」而非取模：用户中途调小间隔时，
        // 取模会让已攒下的轮数错过触发点，白等一整个新周期
        val reached = stateMutex.withLock {
            val count = settingsManager.getExchangeCount() + 1
            val reached = count >= interval
            settingsManager.setExchangeCount(if (reached) 0 else count)
            Log.d(TAG, "Exchange $count/$interval since last summary")
            reached
        }

        if (reached) {
            Log.i(TAG, "Triggering short-term memory summary (interval=$interval reached)")
            service.summarizeShortTermMemories()
        }
    }

    /**
     * 记忆上下文，按「每轮是否会变」拆成两段。
     *
     * 拆分是为了让服务端的自动 prefix cache 能命中：[stable] 拼进首条 system 消息，
     * [tail] 压到对话历史之后。若把每轮都变的相关回忆混进首条 system 消息，
     * 排在它后面的协议说明与全部历史就都成了缓存不命中的内容。
     *
     * @property stable 协议说明 + 用户人设，轮与轮之间基本不变
     * @property tail 相关回忆 + 收尾提醒，随当前输入变化
     */
    data class MemoryContext(val stable: String, val tail: String) {
        companion object {
            val EMPTY = MemoryContext("", "")
        }
    }

    /**
     * 为当前对话构建记忆上下文。
     *
     * 开关开启时 [MemoryContext.stable] **必定**包含 [MemoryOpsProtocol.instructions]
     * （哪怕暂无任何记忆，模型也要知道协议格式才能开始创建）；事实/特质注入，条数受
     * [AppConfig.maxPersonaFacts] 限制；短期/长期记忆按关键词匹配注入，受
     * [AppConfig.maxContextMemories] 限制。
     *
     * 段头/类型标签与协议说明同语种（i18n L4-D，#176）：协议变体文本里按字面引用
     * 这些段头，三处必须同源。
     *
     * @param currentInput 用户当前输入，用于匹配相关的短期/长期记忆
     * @return 两段上下文；记忆关闭时返回 [MemoryContext.EMPTY]
     */
    suspend fun buildContext(
        currentInput: String,
        /**
         * 是否注入文本形式的 MemoryOpsProtocol 说明/提醒（llz e165004）。
         * 工具模式下传 false：模型通过记忆工具读写，两套协议并存会让它
         * 在「输出围栏块」与「调用工具」之间摇摆。人设与相关回忆始终保留。
         */
        includeProtocol: Boolean = true
    ): MemoryContext {
        if (!isMemoryEnabled()) {
            Log.i(TAG, "buildContext skipped: memory disabled, no protocol/persona injected")
            return MemoryContext.EMPTY
        }

        val lang = language()
        val facts = repository.getPersonaFacts(maxCount = config.maxPersonaFacts)
        val recollections = repository.getRelevant(currentInput, maxCount = config.maxContextMemories)
        // 查询与访问记账分离（读写分离）：命中后单独记一次 LRU 权重，整批只落盘一次
        if (recollections.isNotEmpty()) {
            repository.markAccessed(recollections.map { it.id })
        }

        val stable = buildString {
            if (includeProtocol) append(MemoryOpsProtocol.instructions(lang))
            if (facts.isNotEmpty()) {
                if (length > 0) {
                    appendLine()
                    appendLine()
                }
                appendLine(personaHeader(lang))
                facts.forEach { appendLine("- [${it.id}] (${typeLabel(lang, it.type)}) ${it.content}") }
            }
        }.trimEnd()

        val tail = buildString {
            if (recollections.isNotEmpty()) {
                appendLine(recollectionsHeader(lang))
                recollections.forEach { appendLine("- [${it.id}] (${typeLabel(lang, it.type)}) ${it.content}") }
                appendLine()
            }
            // 提醒必须是最后一段：越靠近生成点，模型越不容易忘了输出协议块
            if (includeProtocol) append(MemoryOpsProtocol.reminder(lang))
        }

        Log.d(
            TAG,
            "Context built: ${facts.size} persona fact(s), ${recollections.size} recollection(s), " +
                "${stable.length}+${tail.length} chars injected"
        )
        return MemoryContext(stable, tail)
    }

    /**
     * 获取所有记忆（按重要性排序）。
     */
    suspend fun getAllMemories(): List<MemoryItem> = repository.getAll()

    /**
     * 删除单条记忆。
     */
    suspend fun delete(id: String) = repository.delete(id)

    /**
     * 人工新增一条记忆（「查看记忆」悬浮窗的「新增」入口）。
     *
     * 默认落 FACTUAL 而非短期/长期：[MemoryStore.getRelevant] 只认模型创建时给的 keywords，
     * 手写记忆没有这份列表，只有 persona 通道（[MemoryStore.getPersonaFacts]）每轮全量注入、
     * 不依赖关键词——否则"新增了但模型永远看不见"。重要性 0.9：人亲手写的就是明示意图，
     * 条数封顶按重要性排序时不能挤掉它。
     * 二者都是编辑器初值而非定死口径（第二步，人令 2026-11-14：type/importance 可编）。
     */
    suspend fun addMemory(
        content: String,
        type: MemoryType = MemoryType.FACTUAL,
        importance: Float = 0.9f,
    ): MemoryItem = repository.save(
        MemoryItem(
            id = MemoryItem.newId(),
            content = content,
            type = type,
            importance = importance.coerceIn(0f, 1f),
        )
    )

    /** 人工修改记忆：换 content/type/importance（第二步起可编），id/keywords/访问记录与来源原样保留。 */
    suspend fun updateMemory(id: String, content: String, type: MemoryType, importance: Float) {
        val existing = repository.findById(id) ?: return
        repository.save(existing.copy(content = content, type = type, importance = importance.coerceIn(0f, 1f)))
    }

    /**
     * 获取记忆统计。
     */
    suspend fun getStats(): MemoryStats = repository.getStats()

    /**
     * 获取记忆是否启用。
     */
    fun isMemoryEnabled(): Boolean = settingsManager.isMemoryEnabled()

    /**
     * 清除所有记忆。
     */
    suspend fun clearAll() {
        repository.clear()
        stateMutex.withLock { settingsManager.setExchangeCount(0) }
        Log.i(TAG, "Memory manager reset")
    }

    /**
     * 类型标签（i18n L4-D，#176）：随 AI 语种走，与协议说明变体里的枚举说明对应。
     * 枚举值本身（SHORT_TERM…）是 ASCII 协议件不译，这里译的只是拼给模型看的注释词。
     */
    private fun typeLabel(lang: AiLanguage, type: MemoryType): String = when (lang) {
        AiLanguage.ZH -> when (type) {
            MemoryType.SHORT_TERM -> "短期"
            MemoryType.LONG_TERM -> "长期"
            MemoryType.CORE_TRAIT -> "特质"
            MemoryType.FACTUAL -> "事实"
        }
        AiLanguage.EN -> when (type) {
            MemoryType.SHORT_TERM -> "short-term"
            MemoryType.LONG_TERM -> "long-term"
            MemoryType.CORE_TRAIT -> "core trait"
            MemoryType.FACTUAL -> "fact"
        }
        AiLanguage.JA -> when (type) {
            MemoryType.SHORT_TERM -> "短期"
            MemoryType.LONG_TERM -> "長期"
            MemoryType.CORE_TRAIT -> "特性"
            MemoryType.FACTUAL -> "事実"
        }
    }

    /**
     * 【用户人设】段头（i18n L4-D，#176）。协议说明变体里按字面引用了这两个段头，
     * 文本与头必须同源同变——引用 [MemoryOpsProtocol] 里的同语言常量而不是各写一份。
     */
    private fun personaHeader(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "【用户人设】（永久，可引用 id 更新/删除）"
        AiLanguage.EN -> "[User persona] (permanent; cite the id to update/delete)"
        AiLanguage.JA -> "【ユーザー人物像】（恒久。id を引用して更新/削除）"
    }

    /**
     * 用快照恢复记忆（撤销「清除全部」用）。
     *
     * 只负责记忆条目；[clearAll] 顺带重置的对话轮数计数由调用方（ChatViewModel）
     * 一并还原——那是设置项的职责，不在记忆模块里越界处理。
     *
     * @param snapshot [clearAll] 之前 [getAllMemories] 的结果
     */
    suspend fun restoreAll(snapshot: List<MemoryItem>) {
        if (snapshot.isEmpty()) return
        repository.saveAll(snapshot)
        Log.i(TAG, "Restored ${snapshot.size} memories from undo snapshot")
    }

    /** 【相关回忆】段头（i18n L4-D，#176），同 [personaHeader] 的同源要求。 */
    private fun recollectionsHeader(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "【相关回忆】（关键词匹配，只有相关时才出现，可引用 id 更新/删除）"
        AiLanguage.EN -> "[Related memories] (keyword-matched, only appears when relevant; cite the id to update/delete)"
        AiLanguage.JA -> "【関連する記憶】（キーワード一致。関連する時だけ現れ、id を引用して更新/削除）"
    }
}
