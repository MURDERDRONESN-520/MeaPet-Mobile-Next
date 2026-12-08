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
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * 融合与降级的真值表。双阈 2026-11-20 两轮标定收口（HIGH 全域零污染维持 0.80、
 * MID 空带 (0.5695, 0.5812] 内维持带顶，见 DEFAULT 注），这里钉的是
 * "落在哪一档、走哪条路"，不是"这个分数对不对"。
 */
class RetrievalPolicyTest {

    private fun hit(id: String, score: Float, via: RetrievalPolicy.Via) =
        RetrievalPolicy.Hit(id, score, via)

    @Test
    fun bandsUseInclusiveUpperEdges() {
        assertEquals(RetrievalPolicy.Band.HIGH, RetrievalPolicy.band(0.8f))
        assertEquals(RetrievalPolicy.Band.REFERENCE, RetrievalPolicy.band(0.79f))
        assertEquals(RetrievalPolicy.Band.REFERENCE, RetrievalPolicy.band(RetrievalPolicy.DEFAULT_MID))
        assertEquals(
            RetrievalPolicy.Band.NONE,
            RetrievalPolicy.band(RetrievalPolicy.DEFAULT_MID - 1e-4f),
            "锚点下缘就是 NONE：锚点换成谁，边界跟谁走",
        )
    }

    /** 时间路是确定性算出来的，必须排在模型翻出来的前面；同 id 取高分。 */
    @Test
    fun timeHitsOutrankSemanticHitsAndDedupeKeepsBest() {
        val merged = RetrievalPolicy.merge(
            timeHits = listOf(hit("t1", 1f, RetrievalPolicy.Via.TIME)),
            semanticHits = listOf(hit("s1", 0.95f, RetrievalPolicy.Via.SEMANTIC), hit("t1", 0.4f, RetrievalPolicy.Via.SEMANTIC)),
        )
        assertEquals(listOf("t1", "s1"), merged.map { it.eventId })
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

    /**
     * 时间窗内只有一条时**全取并记满分**：人问"上周三做了什么"，那天那条就是答案，
     * 措辞重合度没资格把它判低分。窗口内多于 top-k 条时才让字面/语义去排。
     */
    @Test
    fun narrowWindowShortCircuitsScoring() {
        val window = TimePhraseResolver.Window(
            from = LocalDate.of(2026, 11, 11), to = LocalDate.of(2026, 11, 11), label = "上周三"
        )
        val one = listOf(EventUnit(id = "in", date = "2026-11-11", content = "去了海边"))
        val hits = RetrievalPolicy.timeShortCircuit(window, one)
        assertNotNull(hits)
        assertEquals(listOf("in"), hits.map { it.eventId })
        assertEquals(1f, hits.first().score)
        assertEquals("上周三", hits.first().phrase)

        val many = (1..5).map { EventUnit(id = "d$it", date = "2026-11-1$it", content = "x") }
        assertNull(RetrievalPolicy.timeShortCircuit(window, many), "窗口内多于 top-k 条时要交回融合排序")
        assertNull(RetrievalPolicy.timeShortCircuit(null, one), "没有时间窗就没有短路")
        assertNull(RetrievalPolicy.timeShortCircuit(window, emptyList()))
    }

    /**
     * 语义主判分（两轮 792 对真机矩阵实测裁定，见 fuse 注）：语义在场它的分就是分，
     * 字面不抬不压；语义缺席字面兜底。旧加权和（0.4/0.6）把 21/33 真命中拖过中阈
     * （端到端 12/33 vs 语义单独 33/33），max(字面,语义) 放标签独中的诱饵过阈，均废。
     */
    @Test
    fun fuseIsSemanticPrimaryWithLexicalFallback() {
        val lexical = listOf(hit("a", 0.5f, RetrievalPolicy.Via.LEXICAL))
        val semantic = listOf(hit("a", 0.9f, RetrievalPolicy.Via.SEMANTIC), hit("b", 0.3f, RetrievalPolicy.Via.SEMANTIC))
        val fused = RetrievalPolicy.fuse(lexical, semantic)
        assertEquals(listOf("a", "b"), fused.map { it.eventId })
        assertEquals(0.9f, fused[0].score, 1e-4f, "双腿在场：语义分说了算，字面不抬")
        assertEquals(RetrievalPolicy.Via.SEMANTIC, fused[0].via)
        assertEquals(0.3f, fused[1].score, 1e-4f, "只有语义腿给分时用它自己的分")

        // 语义在但很低，也不许字面把分抬回中阈之上——那是 max() 实测放进来 58 对污染的路
        val drag = RetrievalPolicy.fuse(
            listOf(hit("d", 0.9f, RetrievalPolicy.Via.LEXICAL)),
            listOf(hit("d", 0.2f, RetrievalPolicy.Via.SEMANTIC)),
        )
        assertEquals(0.2f, drag.single().score, 1e-4f, "字面不压也不抬语义分")
        assertEquals(RetrievalPolicy.Via.SEMANTIC, drag.single().via)

        val onlyLex = RetrievalPolicy.fuse(listOf(hit("c", 0.8f, RetrievalPolicy.Via.LEXICAL)), emptyList())
        assertEquals(listOf("c"), onlyLex.map { it.eventId })
        assertEquals(0.8f, onlyLex.first().score, 1e-4f)
        assertEquals(RetrievalPolicy.Via.LEXICAL, onlyLex.first().via)
        assertEquals(RetrievalPolicy.Band.HIGH, RetrievalPolicy.band(onlyLex.first().score), "单腿满分要能进高分档")
        assertEquals(emptyList(), RetrievalPolicy.fuse(emptyList(), emptyList()))
    }

    /** 库里没有那几天 ≠ 措辞没匹配上：前者走 NO_ENTRY_IN_WINDOW，后者走澄清，见 KnowledgeRetrieverTest。 */
    @Test
    fun lowScoreNeverEscalatesToCloudOrBiggerModel() {
        assertEquals(
            RetrievalPolicy.Route.CLARIFY_THEN_BACKFILL,
            RetrievalPolicy.route(listOf(hit("a", 0.1f, RetrievalPolicy.Via.SEMANTIC)), hasCandidates = true)
        )
    }
}
