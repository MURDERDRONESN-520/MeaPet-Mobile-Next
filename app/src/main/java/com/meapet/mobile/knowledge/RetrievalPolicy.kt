package com.meapet.mobile.knowledge

import java.time.LocalDate

/**
 * 检索融合与双阈值判定——**全是纯函数**，真值表进单测。
 *
 * 双阈值与降级路由照出处 §6.5（继承清单 #4）：
 * - 高分直接注入；中间档注入但标注「参考」；低分**转澄清**；
 * - **不因低分自动升模型**（#4 的理由：单跳低分大多是库里没有或措辞不匹配，换更强模型也变不出知识）；
 * - **不因低分静默走云端**（D23 的理由：云端越顺滑，知识库越不增长）。
 *
 * 阈值 0.8 / 0.6 是**桌面命令语料的起步值**，宠物语料上必须重标定——这条不是注释，
 * 是待清算项：标定前不许对外说"检索质量达标"。
 */
object RetrievalPolicy {

    /** 起步阈值，未标定。 */
    const val DEFAULT_HIGH = 0.8f
    const val DEFAULT_MID = 0.6f

    /** 出处 top-k=3（#9：上下文越长小模型越容易跑偏，对策不是无限扩 k）。日记场景下这等于"最多注三天"。 */
    const val TOP_K = 3

    enum class Band { HIGH, REFERENCE, NONE }

    /** 命中来自哪条路：时间路是确定性算出来的，语义路是模型翻出来的。 */
    enum class Via { TIME, SEMANTIC }

    data class Hit(
        val cardId: String,
        val score: Float,
        val via: Via,
        /** 时间路命中时带上命中的短语，注入块里要写「因为你问的是上周三」。 */
        val phrase: String? = null,
    )

    fun band(score: Float, high: Float = DEFAULT_HIGH, mid: Float = DEFAULT_MID): Band = when {
        score >= high -> Band.HIGH
        score >= mid -> Band.REFERENCE
        else -> Band.NONE
    }

    /**
     * 两路合并。规则只有一条：**时间路优先且视为满分**。
     *
     * 理由不是"时间更准"，而是时间路是确定性算出来的——同一句问话它在同一个库里必然给同一个窗口，
     * 而语义路的输出取决于模型当次怎么翻。把不确定的排在确定的之前，等于让回归测试没法写。
     */
    fun merge(timeHits: List<Hit>, semanticHits: List<Hit>, topK: Int = TOP_K): List<Hit> {
        val byId = LinkedHashMap<String, Hit>()
        (timeHits + semanticHits).forEach { hit ->
            val existing = byId[hit.cardId]
            if (existing == null || hit.score > existing.score) byId[hit.cardId] = hit
        }
        return byId.values.sortedWith(
            compareByDescending<Hit> { it.via == Via.TIME }.thenByDescending { it.score }
        ).take(topK)
    }

    /**
     * 降级路由（§6.5 那张表的运行时出口）。
     *
     * @param hasCandidates 库里到底有没有东西——没东西时"澄清"和"补卡"是两句话，别混着说
     */
    fun route(hits: List<Hit>, hasCandidates: Boolean): Route {
        if (hits.isEmpty()) return if (hasCandidates) Route.CLARIFY_THEN_BACKFILL else Route.EMPTY_LIBRARY
        val best = hits.maxOf { it.score }
        return when (band(best)) {
            Band.HIGH -> Route.INJECT
            Band.REFERENCE -> Route.INJECT_WITH_REFERENCE_TAG
            Band.NONE -> Route.CLARIFY_THEN_BACKFILL
        }
    }

    enum class Route {
        INJECT,
        INJECT_WITH_REFERENCE_TAG,

        /** 先澄清措辞、再考虑补别名/补卡；**不发云端、不升模型**。 */
        CLARIFY_THEN_BACKFILL,

        /** 库里压根没内容——这时候连澄清都不该装作"我再想想"。 */
        EMPTY_LIBRARY,
    }

    /**
     * 时间路：短语解析出窗口 → 直接按日期取候选。解析不出来返回空，交给语义路兜。
     *
     * 这里刻意不做"窗口内条目再打分"：窗口内就是窗口内，分数写 1f 是如实描述，
     * 不是给确定性结果套一个假的可信度刻度。
     */
    fun timeHits(
        question: String,
        today: LocalDate,
        candidatesInWindow: (from: String, to: String) -> List<KnowledgeCard>,
    ): List<Hit> {
        val window = TimePhraseResolver.findWindow(question, today) ?: return emptyList()
        return candidatesInWindow(window.isoFrom, window.isoTo).map {
            Hit(cardId = it.id, score = 1f, via = Via.TIME, phrase = window.label)
        }
    }
}
