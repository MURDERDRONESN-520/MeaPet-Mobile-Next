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

package com.meapet.mobile.knowledge

/**
 * 检索融合与双阈值判定——**全是纯函数**，真值表进单测。
 *
 * 双阈值与降级路由照出处 §6.5（继承清单 #4）：
 * - 高分直接注入；中间档注入但标注「参考」；低分**转澄清**；
 * - **不因低分自动升模型**（#4 的理由：单跳低分大多是库里没有或措辞不匹配，换更强模型也变不出知识）；
 * - **不因低分静默走云端**（D23 的理由：云端越顺滑，知识库越不增长）。
 *
 * 双阈与降级路由照出处 §6.5（继承清单 #4）：
 * - 高分直接注入；中间档注入但标注「参考」；低分**转澄清**；
 * - **不因低分自动升模型**（#4 的理由：单跳低分大多是库里没有或措辞不匹配，换更强模型也变不出知识）；
 * - **不因低分静默走云端**（D23 的理由：云端越顺滑，知识库越不增长）。
 *
 * 双阈已标定收口（rag-threshold-calibration 两轮真机矩阵，evidence 01/03，2026-11-20）：
 * 中阈 0.5812 站在空带上缘——可采纳带 (0.5695, 0.5812]，噪声上缘与真命中下缘只差 0.0117，
 * 偏向带顶是代价不对称的选择（漏召回判澄清是硬伤，污染只多一个「参考」标注）；
 * 高阈 0.80 维持——0.60–0.85 全域零污染（N max 0.5695），没有实测 grounds 移它，
 * 而两轮间噪声上缘实测漂移 +0.014 说明参考带的职能就是吸收这类漂移，带宽是本钱。
 * 标定语料是装置作者人造措辞，真人措辞漂移后须再标定。
 */
object RetrievalPolicy {

    /** 双阈均为实测确认值（见类注）：MID 站可采纳带顶、HIGH 维持现状值。 */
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
     * 两路合并——**语义主判分**（人裁 2026-11-20 另立提案优先解决，同日落地）：
     * 语义腿在场时它的分就是分，字面腿不抬不压；语义腿对该事件缺席时字面分兜底。
     *
     * 依据（rag-threshold-calibration 两轮 792 对真机矩阵，evidence 01/03）：两腿量纲
     * 不可通约——语义真命中 med ~0.70，字面真命中 med 0.178（2-gram 对改述问句稀疏），
     * 加权和把 21/33 个真命中拖过中阈下缘（端到端 12/33 vs 语义单独 33/33），权重网格
     * 单调全劣（0.3/0.7→17、0.4/0.6→12、0.5/0.5→11），per-leg max 归一毁掉绝对置信度，
     * 同分场的 max(字面,语义) 反事实也被实测否掉：标签独中就让字面拿 0.6≥MID，
     * 58 对非目标过阈——**字面分没有资格修改语义分**。
     *
     * 字面腿的活儿因此只剩兜底：没装/没加载嵌入时整条语义路缺席（KnowledgeRetriever
     * 只跑第一条可用语义路）、云端回退没 pick 到的候选（CloudSweepPath 只返回挑中的
     * 条目）——专名、别名与标签命中靠它够到。时间路不走这里（merge/timeShortCircuit）。
     */
    fun fuse(
        lexical: List<Hit>,
        semantic: List<Hit>,
        topK: Int = TOP_K,
    ): List<Hit> {
        val lexById = lexical.associateBy { it.eventId }
        val semById = semantic.associateBy { it.eventId }
        return (lexById.keys + semById.keys).mapNotNull { id ->
            semById[id] ?: lexById[id]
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
