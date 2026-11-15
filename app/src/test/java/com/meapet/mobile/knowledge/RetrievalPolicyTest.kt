package com.meapet.mobile.knowledge

import java.time.LocalDate
import org.junit.Test
import kotlin.test.assertEquals

/**
 * 融合与降级的真值表。阈值本身是**未标定的起步值**，
 * 所以这里钉的是"落在哪一档、走哪条路"，不是"这个分数对不对"。
 */
class RetrievalPolicyTest {

    private fun hit(id: String, score: Float, via: RetrievalPolicy.Via) =
        RetrievalPolicy.Hit(id, score, via)

    @Test
    fun bandsUseInclusiveUpperEdges() {
        assertEquals(RetrievalPolicy.Band.HIGH, RetrievalPolicy.band(0.8f))
        assertEquals(RetrievalPolicy.Band.REFERENCE, RetrievalPolicy.band(0.79f))
        assertEquals(RetrievalPolicy.Band.REFERENCE, RetrievalPolicy.band(0.6f))
        assertEquals(RetrievalPolicy.Band.NONE, RetrievalPolicy.band(0.59f))
    }

    /** 时间路是确定性算出来的，必须排在模型翻出来的前面；同 id 取高分。 */
    @Test
    fun timeHitsOutrankSemanticHitsAndDedupeKeepsBest() {
        val merged = RetrievalPolicy.merge(
            timeHits = listOf(hit("t1", 1f, RetrievalPolicy.Via.TIME)),
            semanticHits = listOf(hit("s1", 0.95f, RetrievalPolicy.Via.SEMANTIC), hit("t1", 0.4f, RetrievalPolicy.Via.SEMANTIC)),
        )
        assertEquals(listOf("t1", "s1"), merged.map { it.cardId })
        assertEquals(RetrievalPolicy.Via.TIME, merged.first().via)
        assertEquals(1f, merged.first().score, "同 id 两路都命中时应保留高分那条")
    }

    @Test
    fun topKIsThree() {
        val many = (1..6).map { hit("id$it", 0.9f, RetrievalPolicy.Via.SEMANTIC) }
        assertEquals(3, RetrievalPolicy.merge(emptyList(), many).size)
    }

    /** 低分既不升模型也不静默走云端（#4 / D23）：出路只有澄清与补卡。 */
    @Test
    fun routesNeverEscalateSilently() {
        assertEquals(
            RetrievalPolicy.Route.INJECT,
            RetrievalPolicy.route(listOf(hit("a", 0.9f, RetrievalPolicy.Via.SEMANTIC)), hasCandidates = true)
        )
        assertEquals(
            RetrievalPolicy.Route.INJECT_WITH_REFERENCE_TAG,
            RetrievalPolicy.route(listOf(hit("a", 0.7f, RetrievalPolicy.Via.SEMANTIC)), hasCandidates = true)
        )
        assertEquals(
            RetrievalPolicy.Route.CLARIFY_THEN_BACKFILL,
            RetrievalPolicy.route(listOf(hit("a", 0.2f, RetrievalPolicy.Via.SEMANTIC)), hasCandidates = true)
        )
        assertEquals(
            RetrievalPolicy.Route.CLARIFY_THEN_BACKFILL,
            RetrievalPolicy.route(emptyList(), hasCandidates = true)
        )
        // 库里压根没东西时不装作"我再想想"
        assertEquals(RetrievalPolicy.Route.EMPTY_LIBRARY, RetrievalPolicy.route(emptyList(), hasCandidates = false))
    }

    @Test
    fun timePathFiltersByWindowAndLabelsThePhrase() {
        val today = LocalDate.of(2026, 11, 18)
        val cards = listOf(
            KnowledgeCard(id = "in", content = "去了海边", date = "2026-11-11"),
            KnowledgeCard(id = "out", content = "别的日子", date = "2026-11-05"),
        )
        val hits = RetrievalPolicy.timeHits("上周三做了什么", today) { from, to ->
            cards.filter { it.date!! >= from && it.date!! <= to }
        }
        assertEquals(listOf("in"), hits.map { it.cardId })
        assertEquals("上周三", hits.first().phrase)
        assertEquals(1f, hits.first().score)
    }

    /** 没有时间词时时间路该完全沉默，把问题让给语义路。 */
    @Test
    fun timePathSilentWithoutPhrase() {
        val hits = RetrievalPolicy.timeHits("我们聊过什么", LocalDate.of(2026, 11, 18)) { _, _ ->
            error("不该被调用")
        }
        assertEquals(emptyList(), hits)
    }
}
