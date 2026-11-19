package com.meapet.mobile.knowledge

/**
 * 检索融合与双阈值判定——**全是纯函数**，真值表进单测。
 *
 * 双阈值与降级路由照出处 §6.5（继承清单 #4）：
 * - 高分直接注入；中间档注入但标注「参考」；低分**转澄清**；
 * - **不因低分自动升模型**（#4 的理由：单跳低分大多是库里没有或措辞不匹配，换更强模型也变不出知识）；
 * - **不因低分静默走云端**（D23 的理由：云端越顺滑，知识库越不增长）。
 *
 * 高阈 0.8 是**桌面命令语料的起步值**（未标定）；中阈 0.5812 是端侧 dense 腿首个真命中的
 * 实测锚点（改述问句 e2e 读数，evidence/rag-embedding-dlc-path/03，人裁 2026-11-20
 * 采纳、否掉 0.6 占位）。仍是待清算项：0.8 与 0.5812 下方的无人区都未在宠物语料上扫过，
 * 标定前不许对外说"检索质量达标"。
 */
object RetrievalPolicy {

    /** 中阈＝实测锚点（单样本）；高阈＝未标定起步值。下界与高阈归 rag-threshold-calibration。 */
    const val DEFAULT_HIGH = 0.8f
    const val DEFAULT_MID = 0.5812f

    /** 出处 top-k=3（#9：上下文越长小模型越容易跑偏，对策不是无限扩 k）。v3 调取以事件为单位 ⇒ 等于"最多注三个事件"；「一天一篇」只是总结请求的颗粒度，不约束调取。 */
    const val TOP_K = 3

    enum class Band { HIGH, REFERENCE, NONE }

    /** 命中来自哪条路：时间路是确定性算出来的，字面路是端侧算出来的，语义路是模型/嵌入给的。 */
    enum class Via { TIME, LEXICAL, SEMANTIC }

    data class Hit(
        /** 命中的**事件** id（检索单位是事件，v3）。 */
        val eventId: String,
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
            val existing = byId[hit.eventId]
            if (existing == null || hit.score > existing.score) byId[hit.eventId] = hit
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

        /**
         * 时间窗解析出来了，但那几天一条都没记。
         * 这跟"措辞没匹配上"是两句话：澄清只会让人换个说法再问一次，而答案是没有那天。
         */
        NO_ENTRY_IN_WINDOW,
    }

    /**
     * 两路分数加权融合。出处 §6.3 的原式是"归一化后加权求和"，这里有一处**刻意的偏离**，
     * 而且不偏离就跑不通：桌面方案里 dense 与 sparse **两条腿恒在**，权重和恒为 1，
     * 单腿满分也只落到 0.6，够不着 0.8 的高分档——那在桌面无所谓，两条腿迟早都会给分。
     * 而 MeaPet 默认档**语义腿可能整条缺席**（没装端侧嵌入、云端回退也没开），
     * 照原式字面命中 0.9 会被折成 0.36，高分档永久不可达，结果是"库里明明有，一律走澄清"。
     * ⇒ 按**实际在场的腿**归一：缺席的腿不占分母。两腿都给分时按权重加权，一致性好；
     *   单腿给分时用它自己的分，刻度不被另一条腿的缺席拖走。
     *
     * 权重 0.4 字面 / 0.6 语义是**未标定起步值**：它偏语义，是因为语义腿在默认档更容易整条缺席，
     * 在场时话语权要够。真标定要拿宠物语料跑召回集。
     */
    fun fuse(
        lexical: List<Hit>,
        semantic: List<Hit>,
        lexicalWeight: Float = 0.4f,
        semanticWeight: Float = 0.6f,
        topK: Int = TOP_K,
    ): List<Hit> {
        val lexById = lexical.associateBy { it.eventId }
        val semById = semantic.associateBy { it.eventId }
        return (lexById.keys + semById.keys).mapNotNull { id ->
            val lex = lexById[id]?.score ?: 0f
            val sem = semById[id]?.score ?: 0f
            val denom = (if (lex > 0f) lexicalWeight else 0f) + (if (sem > 0f) semanticWeight else 0f)
            if (denom <= 0f) return@mapNotNull null
            val score = ((lex * lexicalWeight + sem * semanticWeight) / denom).coerceIn(0f, 1f)
            val via = if (sem > lex) Via.SEMANTIC else Via.LEXICAL
            Hit(id, score, via)
        }.sortedByDescending { it.score }.take(topK)
    }

    /**
     * 时间路命中。
     *
     * @param scopedInWindow 窗口内已有的**事件单元**；条数 ≤ [TOP_K] 时**全取且记满分**——
     *   人问"上周三做了什么"而那天只记了一个事件，那个事件就是答案，
     *   不该让措辞重合度把它判低分。窗口内事件多（"上周"7 天 n 事件）时才需要
     *   字面/语义在窗口里再排一次，所以这里返回 null 让调用方去融合。
     */
    fun timeShortCircuit(
        window: TimePhraseResolver.Window?,
        scopedInWindow: List<EventUnit>,
        topK: Int = TOP_K,
    ): List<Hit>? {
        if (window == null || scopedInWindow.isEmpty() || scopedInWindow.size > topK) return null
        return scopedInWindow.map { Hit(it.id, 1f, Via.TIME, window.label) }
    }
}
