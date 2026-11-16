package com.meapet.mobile.knowledge

import java.time.LocalDate

/**
 * 知识库检索编排：**时间先收窄，字面与语义再排序**，最后交 [RetrievalPolicy] 定档。
 *
 * 三层的次序不是排版需要，是各自的能力形状决定的：
 * - **时间路**是确定性计算，且"上周三"这种问法主键就是日期——所以它是**过滤器**不是打分器，
 *   窗口内只有一条时直接就是答案，不该让措辞重合度去判它低分；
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
        /** 命中条目的正文（按 id 取），注入块直接渲染用；检索器手里现成，不必调用方再查一次库。 */
        val cards: Map<String, KnowledgeCard> = emptyMap(),
    )

    suspend fun retrieve(question: String): Outcome {
        val all = repository.retrievable()
        if (all.isEmpty()) return Outcome(emptyList(), RetrievalPolicy.Route.EMPTY_LIBRARY)

        val window = TimePhraseResolver.findWindow(question, today())
        val scoped = if (window == null) all else all.filter { card ->
            val d = card.date
            d != null && d >= window.isoFrom && d <= window.isoTo
        }

        // 窗口解析出来却空：说"我再想想"是撒谎，那几天就是没记
        if (window != null && scoped.isEmpty()) {
            return Outcome(emptyList(), RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW, window.label)
        }

        RetrievalPolicy.timeShortCircuit(window, scoped)?.let { shortcut ->
            val byId = scoped.associateBy { it.id }
            return Outcome(shortcut, RetrievalPolicy.Route.INJECT, window?.label, byId.filterKeys { id ->
                shortcut.any { it.cardId == id }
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
            byId.filterKeys { id -> fused.any { it.cardId == id } },
        )
    }

    /** 命中埋点（ChatService 事后转后台调，写盘走仓库同一条 persist）。 */
    suspend fun recordHits(cardIds: List<String>) {
        val now = System.currentTimeMillis()
        cardIds.forEach { repository.touchHit(it, now) }
    }
}
