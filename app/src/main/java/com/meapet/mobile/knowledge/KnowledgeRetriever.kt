package com.meapet.mobile.knowledge

import java.time.LocalDate

/**
 * 知识库检索编排：**时间先收窄，字面与语义再排序**，最后交 [RetrievalPolicy] 定档。
 *
 * 入口处有一层**薄投影**（v3 人裁折中：调取以事件为单位，落盘以天为单位）：
 * 仓库里的天记录经 [KnowledgeCard.toEventUnits] 投影成 [EventUnit] 才进三腿——
 * 时间窗过滤、打分、候选、注入都跑在事件上，天记录只在这个函数里露面。
 *
 * 三层的次序不是排版需要，是各自的能力形状决定的：
 * - **时间路**是确定性计算，且"上周三"这种问法主键就是日期——所以它是**过滤器**不是打分器，
 *   窗口内事件不多于 top-k 时直接就是答案，不该让措辞重合度去判它低分；
 * - **字面路**端侧零依赖、零出端，专名与别名靠它兜；
 * - **语义路**是可插拔的（[SemanticPath]）：端侧嵌入是主路，没装嵌入时云端逐条翻作回退。
 *   语义这个细分上 embedding 更优，云端的优势在 Agent 型任务——分工按能力划。
 *
 * 本类不碰网络、不碰 Android 组件，注入的 [semanticPaths] 在单测里换成假实现就能整条跑通。
 */
class KnowledgeRetriever(
    val repository: KnowledgeRepository,
    private val semanticPaths: List<SemanticPath>,
    private val today: () -> LocalDate = { LocalDate.now() },
) {

    data class Outcome(
        val hits: List<RetrievalPolicy.Hit>,
        val route: RetrievalPolicy.Route,
        /** 解析到的时间短语，注入块要写"你问的是上周三"，澄清文案也要用它。 */
        val timePhrase: String? = null,
        /** 命中的事件单元（按事件 id 取），注入块直接渲染用；检索器手里现成，不必调用方再查一次库。 */
        val units: Map<String, EventUnit> = emptyMap(),
    )

    suspend fun retrieve(question: String): Outcome {
        val records = repository.retrievable()
        if (records.isEmpty()) return Outcome(emptyList(), RetrievalPolicy.Route.EMPTY_LIBRARY)

        // 薄投影：检索面以事件为单位。天记录全 ACTIVE 但事件列表全空时 units 也为空——
        // 这属于"记了天却没事件"的边角，往下走自然落进澄清/空窗，不另设出口。
        val units = records.flatMap { it.toEventUnits() }

        val window = TimePhraseResolver.findWindow(question, today())
        val scoped = if (window == null) units else units.filter { unit ->
            // ISO 日期是定长 `yyyy-MM-dd`，字典序即时间序，所以直接比字符串
            unit.date >= window.isoFrom && unit.date <= window.isoTo
        }

        // 窗口解析出来却空：说"我再想想"是撒谎，那几天就是没记
        if (window != null && scoped.isEmpty()) {
            return Outcome(emptyList(), RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW, window.label)
        }

        RetrievalPolicy.timeShortCircuit(window, scoped)?.let { shortcut ->
            val byId = scoped.associateBy { it.id }
            return Outcome(shortcut, RetrievalPolicy.Route.INJECT, window?.label, byId.filterKeys { id ->
                shortcut.any { it.eventId == id }
            })
        }

        val lexical = LexicalPath.hits(question, scoped)
        // 语义腿**只跑第一条可用的**：端侧嵌入是主路，装了它就不该再白跑一次云端回退——
        // 回退的存在理由正是"没导入 embedding"，不是"多一路投票"。
        val semantic = semanticPaths.firstOrNull { it.available }?.score(question, scoped).orEmpty()
        val fused = RetrievalPolicy.fuse(lexical, semantic)
        val byId = scoped.associateBy { it.id }
        return Outcome(
            fused,
            RetrievalPolicy.route(fused, hasCandidates = true),
            window?.label,
            byId.filterKeys { id -> fused.any { it.eventId == id } },
        )
    }

    /** 命中埋点：落**事件**上（ChatService 事后转后台调，写盘走仓库同一条 persist）。 */
    suspend fun recordEventHits(eventIds: List<String>) {
        val now = System.currentTimeMillis()
        eventIds.forEach { repository.touchEventHit(it, now) }
    }
}
