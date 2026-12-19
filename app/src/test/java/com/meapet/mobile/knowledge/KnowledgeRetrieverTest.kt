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

import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
/**
 * 检索编排的装机前验证：拿临时目录 + 假语义路把三层次序钉住。
 * v3 起检索单位是**事件**：天记录在入口被薄投影成事件单元，下游只见单元。
 *
 * 这里刻意**不测云端**（`CloudSweepPath` 自己那层的网络行为要等配了 Key 的装机实测），
 * 但假路能证明一件更重要的事：语义腿不可用时，字面腿仍然给得出召回——
 * 默认档不该出现"没装嵌入也没网就彻底查不了"。
 */
class KnowledgeRetrieverTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 11, 18)

    private class FakeSemantic(
        private val scores: Map<String, Float>,
        private val on: Boolean = true,
    ) : SemanticPath {
        var calls = 0
        override val available: Boolean get() = on
        override suspend fun score(question: String, candidates: List<EventUnit>) =
            candidates.mapNotNull { unit -> scores[unit.id]?.let { s -> calls++; RetrievalPolicy.Hit(unit.id, s, RetrievalPolicy.Via.SEMANTIC) } }
    }

    private class ExplodingSemantic : SemanticPath {
        override val available = false
        override suspend fun score(question: String, candidates: List<EventUnit>) =
            throw AssertionError("available=false 的实现不该被调用")
    }

    /** 未装载的端侧嵌入主路（available=false 档位的形状）：真构造签名 + 不在场的引擎。 */
    private fun unreadyEmbeddingPath() = LocalEmbeddingPath(
        com.meapet.mobile.knowledge.embedding.FakeTextEmbedder(ready = false),
        com.meapet.mobile.knowledge.embedding.FakeEventVectorIndex(),
    )

    private suspend fun repoWith(vararg cards: KnowledgeCard): KnowledgeRepository {
        val repo = KnowledgeRepository(tmp.newFolder())
        cards.forEach { repo.save(it) }
        return repo
    }

    /**
     * 一天一记录、事件扛检索面：事件 id 就用这里的 `id`（命中断言都对着它），
     * 散文正文写什么都行——检索不读它。
     */
    private fun card(
        id: String,
        date: String,
        text: String,
        tags: List<String> = emptyList(),
        events: List<KnowledgeEvent>? = null,
    ) = KnowledgeCard(
        id = "rec-$id",
        date = date,
        content = "（$id 的散文，检索不读）",
        events = events ?: listOf(KnowledgeEvent(id = id, text = text, tags = tags)),
    )

    @Test
    fun emptyLibraryShortCircuitsEverything() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        val fake = FakeSemantic(emptyMap())
        val out = KnowledgeRetriever(repo, listOf(fake)) { today }.retrieve("上周三做了什么")
        assertEquals(RetrievalPolicy.Route.EMPTY_LIBRARY, out.route)
        assertEquals(0, fake.calls, "空库不该白跑一次语义")
    }

    /** 窗口内只有一条＝答案已定位，语义腿一次都不该被调用。 */
    @Test
    fun narrowWindowSkipsSemanticEntirely() = runTest {
        val repo = repoWith(
            card("wed", "2026-11-11", "主人带我去看了海"),
            card("other", "2026-11-05", "别的日子"),
        )
        val fake = FakeSemantic(mapOf("wed" to 0.9f))
        val out = KnowledgeRetriever(repo, listOf(fake)) { today }.retrieve("上周三我们做了什么")
        assertEquals(RetrievalPolicy.Route.INJECT, out.route)
        assertEquals(listOf("wed"), out.hits.map { it.eventId })
        assertEquals("上周三", out.timePhrase)
        assertEquals(0, fake.calls)
    }

    @Test
    fun emptyWindowSaysThereIsNoEntryNotLetsThink() = runTest {
        val repo = repoWith(card("a", "2026-11-05", "上周的事"))
        val out = KnowledgeRetriever(repo, listOf(FakeSemantic(emptyMap()))) { today }
            .retrieve("上周三我们做了什么")
        assertEquals(RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW, out.route)
        assertEquals("上周三", out.timePhrase)
    }

    /** 默认档最要紧的一条：语义腿不可用时，字面腿仍然要能召回。 */
    @Test
    fun lexicalLegStillCarriesRecallWithoutSemantic() = runTest {
        val repo = repoWith(
            card("sea", "2026-11-02", "主人带我去海边玩了", tags = listOf("海边")),
            card("home", "2026-11-03", "在家下棋"),
        )
        val out = KnowledgeRetriever(repo, listOf(ExplodingSemantic())) { today }
            .retrieve("海边那次是谁带我去的")
        assertEquals(listOf("sea"), out.hits.map { it.eventId })
        assertEquals(RetrievalPolicy.Via.LEXICAL, out.hits.first().via)
    }

    @Test
    fun wideWindowFallsBackToFusionRanking() = runTest {
        val week = (9..15).map { card("d$it", "2026-11-$it", "第${it}号的事") }
        val repo = repoWith(*week.toTypedArray())
        val fake = FakeSemantic(mapOf("d12" to 0.95f, "d14" to 0.7f, "d9" to 0.6f, "d11" to 0.5f))
        val out = KnowledgeRetriever(repo, listOf(fake)) { today }.retrieve("上周哪天去了海边")
        assertNotNull(out.hits.firstOrNull())
        assertEquals("d12", out.hits.first().eventId, "窗口内多于 top-k 条时要按融合分排")
        assertEquals(3, out.hits.size, "top-k=3＝最多注三个事件（v3 调取以事件为单位）")
    }

    /** 低把握不注入也不许升级——问话里不能带时间词，否则先被时间路判成"那几天没记"。 */
    @Test
    fun lowConfidenceClarifiesInsteadOfInjecting() = runTest {
        val repo = repoWith(card("a", "2026-11-02", "普通的一天"))
        val fake = FakeSemantic(mapOf("a" to 0.1f))
        val out = KnowledgeRetriever(repo, listOf(fake)) { today }.retrieve("我们在哪看过雪")
        assertEquals(RetrievalPolicy.Route.CLARIFY_THEN_BACKFILL, out.route)
    }

    /** 端侧嵌入是主路，但它现在不可用：不可用的实现一次都不该被调用，回退路照常跑。 */
    @Test
    fun unavailablePathIsSkippedAndFallbackStillRuns() = runTest {
        val repo = repoWith(card("a", "2026-11-02", "去了海边"))
        val cloud = FakeSemantic(mapOf("a" to 0.88f))
        val out = KnowledgeRetriever(repo, listOf(unreadyEmbeddingPath(), cloud)) { today }
            .retrieve("海边那次")
        assertEquals(listOf("a"), out.hits.map { it.eventId })
        assertEquals(1, cloud.calls)
        assertEquals(RetrievalPolicy.Via.SEMANTIC, out.hits.first().via)
    }

    /** 两条语义腿都可用时只跑第一条：回退的存在理由是"没导入 embedding"，不是"多一路投票"。 */
    @Test
    fun onlyFirstAvailableSemanticLegRuns() = runTest {
        val repo = repoWith(card("a", "2026-11-02", "去了海边"))
        val primary = FakeSemantic(mapOf("a" to 0.95f))
        val fallback = FakeSemantic(mapOf("a" to 0.4f))
        val out = KnowledgeRetriever(repo, listOf(primary, fallback)) { today }.retrieve("海边那次")
        assertEquals(1, primary.calls)
        assertEquals(0, fallback.calls, "主路在场时回退不该再外发一次")
        assertEquals(RetrievalPolicy.Via.SEMANTIC, out.hits.first().via)
    }

    /** 主路不可用时回退必须顶上——回退挂着当装饰等于默认档没有语义。 */
    @Test
    fun fallbackRunsWhenPrimaryUnavailable() = runTest {
        val repo = repoWith(card("a", "2026-11-02", "去了海边"))
        val fallback = FakeSemantic(mapOf("a" to 0.9f))
        val out = KnowledgeRetriever(repo, listOf(unreadyEmbeddingPath(), fallback)) { today }.retrieve("海边那次")
        assertEquals(1, fallback.calls)
        assertEquals(listOf("a"), out.hits.map { it.eventId })
    }

    /** v3 薄投影：一天两条事件是两个检索单元（date 跟天走）；记了天没事件的天投影不出单元。 */
    @Test
    fun dayRecordProjectsToPerEventUnitsWithDayDate() = runTest {
        val repo = repoWith(
            card(
                "busy", "2026-11-11", "不管散文写什么",
                events = listOf(
                    KnowledgeEvent(id = "e-sea", text = "主人带我去看了海"),
                    KnowledgeEvent(id = "e-park", text = "傍晚去了公园"),
                ),
            ),
            card("bare", "2026-11-12", "只有散文没写事件"),
        )
        val out = KnowledgeRetriever(repo, listOf(ExplodingSemantic())) { today }
            .retrieve("上周三我们做了什么")

        assertEquals(RetrievalPolicy.Route.INJECT, out.route)
        assertEquals(setOf("e-sea", "e-park"), out.units.keys)
        assertEquals("2026-11-11", out.units["e-sea"]?.date, "事件单元的 date 是它所属的天")
        assertEquals("主人带我去看了海", out.units["e-sea"]?.content)
        assertFalse(
            out.units.values.any { it.date == "2026-11-12" },
            "没事件的天不能拿散文冒充事件",
        )
        assertTrue(out.timePhrase == "上周三")
    }

    /**
     * A8（人裁 2026-12-18）：语义路运行时断了——检索照跑（字面腿兜底、route 照判 CLARIFY），
     * 但断的原因带进 Outcome.fault，不再与"真没查到"塌成同一个空。
     */
    @Test
    fun semanticFailureKeepsRetrievalRunningAndCarriesFault() = runTest {
        val repo = repoWith(card("sea", "2026-11-02", "主人带我去海边玩了", tags = listOf("海边")))
        val broken = object : SemanticPath {
            override val available = true
            override suspend fun score(question: String, candidates: List<EventUnit>): List<RetrievalPolicy.Hit> =
                throw SemanticSearchFailure(
                    SemanticSearchFault(SemanticSearchFault.Kind.NETWORK, detail = "connection reset"),
                )
        }
        val out = KnowledgeRetriever(repo, listOf(broken)) { today }
            .retrieve("海边那次是谁带我去的")
        assertEquals(listOf("sea"), out.hits.map { it.eventId }, "字面腿照常召回")
        assertEquals(RetrievalPolicy.Via.LEXICAL, out.hits.first().via)
        assertEquals(SemanticSearchFault.Kind.NETWORK, out.fault?.kind)
        assertEquals("connection reset", out.fault?.detail)
    }

    /** 契约类故障带 outcome 与网关原文进 fault（CloudSweep 末次上报的形状，经检索器透传）。 */
    @Test
    fun contractFailureFaultCarriesOutcomeAndGatewayDetail() = runTest {
        val repo = repoWith(card("a", "2026-11-02", "普通的一天"))
        val broken = object : SemanticPath {
            override val available = true
            override suspend fun score(question: String, candidates: List<EventUnit>): List<RetrievalPolicy.Hit> =
                throw SemanticSearchFailure(
                    SemanticSearchFault(
                        SemanticSearchFault.Kind.CONTRACT,
                        outcome = com.meapet.mobile.client.model.CompletionOutcome.ReasoningOnly,
                        detail = "quota exceeded",
                    ),
                )
        }
        val out = KnowledgeRetriever(repo, listOf(broken)) { today }.retrieve("我们在哪看过雪")
        assertEquals(RetrievalPolicy.Route.CLARIFY_THEN_BACKFILL, out.route)
        assertEquals(SemanticSearchFault.Kind.CONTRACT, out.fault?.kind)
        assertEquals(
            com.meapet.mobile.client.model.CompletionOutcome.ReasoningOnly,
            out.fault?.outcome,
        )
        assertEquals("quota exceeded", out.fault?.detail)
    }
}
