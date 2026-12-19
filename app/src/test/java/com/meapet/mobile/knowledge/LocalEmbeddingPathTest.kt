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

import com.meapet.mobile.knowledge.embedding.FakeEventVectorIndex
import com.meapet.mobile.knowledge.embedding.FakeTextEmbedder
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 端侧 dense 腿的契约形状。分数与融合档位的"对不对"归标定（rag-threshold-calibration），
 * 这里钉的是：instruct 只在查询侧、cosine 只算已存的向量、缺席与错配都是跳过不是崩溃。
 */
class LocalEmbeddingPathTest {

    private fun unit(id: String, content: String = "正文") =
        EventUnit(id = id, date = "2026-11-11", content = content)

    /** 与探针/第二刀读数同文的哨兵前缀：换措辞等于换基准，标定读数全部作废——所以这里逐字钉住。 */
    private val instructPrefix =
        "Instruct: 给定一个用户的问题，从该用户的日记条目中找出能回答该问题的相关日记\nQuery:"

    @Test
    fun querySideCarriesInstructPrefixAndStoredSideIsNeverEmbedded() = runTest {
        val embedder = FakeTextEmbedder(result = floatArrayOf(1f, 0f))
        val index = FakeEventVectorIndex(dim = 2).apply {
            map["sea"] = floatArrayOf(1f, 0f)
            map["home"] = floatArrayOf(0f, 1f)
        }
        val out = LocalEmbeddingPath(embedder, index).score("海边那次", listOf(unit("sea"), unit("home")))

        assertEquals(1, embedder.calls.size, "只嵌查询一次：被存侧的向量已经落库，不现算")
        assertEquals(instructPrefix + "海边那次", embedder.calls.single())
        assertEquals(listOf("sea"), out.map { it.eventId }, "正交向量 cosine=0 被滤掉")
        assertEquals(1f, out.single().score, 1e-4f)
        assertEquals(RetrievalPolicy.Via.SEMANTIC, out.single().via)
    }

    @Test
    fun negativeCosineClampsAndDrops() = runTest {
        val embedder = FakeTextEmbedder(result = floatArrayOf(1f, 0f))
        val index = FakeEventVectorIndex(dim = 2).apply {
            map["opp"] = floatArrayOf(-1f, 0f)
        }
        val out = LocalEmbeddingPath(embedder, index).score("问题", listOf(unit("opp")))
        assertTrue(out.isEmpty(), "负相关＝无关＝0 分，不给'方向相反'发分去污染融合")
    }

    @Test
    fun missingVectorAndPerVecDimMismatchAreSkipped() = runTest {
        val embedder = FakeTextEmbedder(result = floatArrayOf(1f, 0f))
        val index = FakeEventVectorIndex(dim = 2).apply {
            map["bad"] = floatArrayOf(1f, 0f, 0f)
        }
        val out = LocalEmbeddingPath(embedder, index).score("问题", listOf(unit("bad"), unit("no-vec")))
        assertTrue(out.isEmpty(), "没向量的候选与维数错配的行都是跳过，不崩不发安慰分")
    }

    @Test
    fun queryDimMismatchWithIndexDimReportsFailureNotSilence() = runTest {
        val embedder = FakeTextEmbedder(result = floatArrayOf(1f, 0f, 0f))
        val index = FakeEventVectorIndex(dim = 2)
        // A8：模型在场（available=true）却算不出对得上的向量，是被吞的真问题，不是"没查到"
        val failure = assertFailsWith<SemanticSearchFailure> {
            LocalEmbeddingPath(embedder, index).score("问题", listOf(unit("a")))
        }
        assertEquals(SemanticSearchFault.Kind.EMBED, failure.fault.kind)
        assertTrue(failure.fault.detail.orEmpty().contains("维"), "原因要带出维度错配这个事实")
    }

    /** 前向失败（embed 返回 null）同样是 EMBED 故障——此前这里塌成空列表，与真无命中同形。 */
    @Test
    fun embedderReturningNullReportsEmbedFailure() = runTest {
        val embedder = FakeTextEmbedder(ready = true, result = null)
        val index = FakeEventVectorIndex(dim = 2).apply { map["a"] = floatArrayOf(1f, 0f) }
        val failure = assertFailsWith<SemanticSearchFailure> {
            LocalEmbeddingPath(embedder, index).score("问题", listOf(unit("a")))
        }
        assertEquals(SemanticSearchFault.Kind.EMBED, failure.fault.kind)
        assertEquals(1, embedder.calls.size, "确实发起过一次前向才判定它失败")
    }

    @Test
    fun resultsSortDescendingByScore() = runTest {
        val embedder = FakeTextEmbedder(result = floatArrayOf(1f, 0f))
        val index = FakeEventVectorIndex(dim = 2).apply {
            map["mid"] = floatArrayOf(0.8f, 0.6f)
            map["top"] = floatArrayOf(1f, 0f)
        }
        val out = LocalEmbeddingPath(embedder, index).score("问题", listOf(unit("mid"), unit("top")))
        assertEquals(listOf("top", "mid"), out.map { it.eventId })
        assertEquals(1f, out[0].score, 1e-4f)
        assertEquals(0.8f, out[1].score, 1e-4f)
    }

    @Test
    fun unavailableGatesDoNotTouchTheEmbedder() = runTest {
        val notReady = FakeTextEmbedder(ready = false, result = floatArrayOf(1f))
        val index = FakeEventVectorIndex(dim = 1).apply { map["a"] = floatArrayOf(1f) }
        assertFalse(LocalEmbeddingPath(notReady, index).available)
        assertTrue(LocalEmbeddingPath(notReady, index).score("问题", listOf(unit("a"))).isEmpty())
        assertEquals(0, notReady.calls.size, "引擎不在场的档位连一次前向都不该发起")

        val disabled = FakeTextEmbedder(result = floatArrayOf(1f))
        val gated = LocalEmbeddingPath(disabled, index, enabled = { false })
        assertFalse(gated.available)
        assertTrue(gated.score("问题", listOf(unit("a"))).isEmpty())
        assertEquals(0, disabled.calls.size)
    }
}
