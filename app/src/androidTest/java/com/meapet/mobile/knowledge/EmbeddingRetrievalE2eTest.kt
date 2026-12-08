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

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.db.KnowledgeDatabase
import com.meapet.mobile.db.KnowledgeVecRow
import com.meapet.mobile.db.toByteArrayLe
import com.meapet.mobile.db.toFloatVector
import com.meapet.mobile.knowledge.embedding.EmbeddingEngine
import com.meapet.mobile.knowledge.embedding.EmbeddingIndexer
import com.meapet.mobile.knowledge.embedding.EmbeddingModelManager
import com.meapet.mobile.knowledge.embedding.EventVectorIndex
import com.meapet.mobile.knowledge.embedding.ReembeddingKnowledgeStore
import java.io.File
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 嵌入主路（dense 腿）端到端真机读数（athena 项 rag-embedding-dlc-path 第三刀）。
 *
 * 真引擎（filesDir/embedding_model 的 int8 单图，与生产同一份文件、同一个 OrtSession 共享——
 * 不另开一份省内存）+ 真 Room 运行时的**内存库**（knowledge_vec 同一张表同一个 DAO，
 * 绝不碰用户真库）+ 内存假库当日记库。两组读数：
 *
 * - **dense 腿 top-k**：改述问句（问「赶海拾贝」，事件写「在海边捡了一下午贝壳」——
 *   两边 2-gram 零重合，字面腿天然沉默），断言 top-1 是那条事件、走 SEMANTIC；
 *   分数落哪一档**只记录不断言**——Qwen3 家族真命中 ~0.5–0.6 对起步中阈 0.6 的边界
 *   归 rag-threshold-calibration，这里不越界（项提案写明的分工）。
 * - **异步重嵌（D5）**：写路立即返回且向量不在场（证明没阻塞在嵌入上）、随后向量到场；
 *   中途取消停在块边界、快照不再增长；回填剪孤儿。
 */
@RunWith(AndroidJUnit4::class)
class EmbeddingRetrievalE2eTest {

    /** 真 Room 内存库上的向量索引：同表同 DAO 同编解码，只把"盘"换成内存。 */
    private class InMemoryVecIndex(
        private val db: KnowledgeDatabase,
        override val dim: Int,
    ) : EventVectorIndex {
        private val mutex = Mutex()
        override suspend fun snapshot(): Map<String, FloatArray> = mutex.withLock {
            db.knowledgeDao().allVecs()
                .filter { it.dim == dim }
                .associate { it.eventId to it.vec.toFloatVector() }
        }

        override suspend fun upsert(entries: List<Pair<String, FloatArray>>) = mutex.withLock {
            db.knowledgeDao().upsertVecs(entries.map { KnowledgeVecRow(it.first, dim, it.second.toByteArrayLe()) })
        }

        override suspend fun remove(eventIds: List<String>) {
            mutex.withLock { db.knowledgeDao().deleteVecs(eventIds) }
        }

        override suspend fun clearAll() {
            mutex.withLock { db.knowledgeDao().deleteAllVecs() }
        }
    }

    private fun engine(): EmbeddingEngine =
        (InstrumentationRegistry.getInstrumentation().targetContext
            .applicationContext as MeaPetApplication).container.embeddingEngine

    private fun requireModelOnDevice() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.filesDir, "embedding_model")
        val missing = EmbeddingModelManager.REQUIRED_MODEL_FILES.filter {
            !File(dir, it).let { f -> f.exists() && f.length() > 0 }
        }
        assertTrue(
            "嵌入模型不在位（缺 $missing，dir=$dir）——装机轮要求先有模型文件再跑本测试",
            missing.isEmpty(),
        )
    }

    private fun newVecIndex(): InMemoryVecIndex {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(ctx, KnowledgeDatabase::class.java).build()
        return InMemoryVecIndex(db, EmbeddingEngine.EMBED_DIM)
    }

    private fun rssKb(): Long {
        val m = Regex("VmRSS:\\s+(\\d+) kB").find(
            File("/proc/self/status").readText()
        ) ?: return -1
        return m.groupValues[1].toLong()
    }

    // ── 组 A：dense 腿 top-k（改述问句，字面零重合）──────────────────

    @Test
    fun denseLegTopKOnParaphraseQuery() = runBlocking {
        requireModelOnDevice()
        val engine = engine()
        val vecIndex = newVecIndex()
        val store = FakeKnowledgeStore()
        val lastWednesday = seedParaphraseLibrary(store)

        val rssBefore = rssKb()
        val indexer = EmbeddingIndexer(engine, vecIndex, CoroutineScope(Dispatchers.Default))
        val t0 = System.nanoTime()
        val backfilled = indexer.backfillAll(store)
        val backfillMs = (System.nanoTime() - t0) / 1e6

        val path = LocalEmbeddingPath(engine, vecIndex)
        assertTrue("模型在位时主路必须 available", path.available)
        val retriever = KnowledgeRetriever(repository = store, semanticPaths = listOf(path))

        val query = "赶海拾贝是哪天来着？"
        // 字面腿沉默的前置条件要实证在 JSON 里，不能靠口说
        val queryGrams = query.windowed(2).toSet()
        val targetText = "在海边捡了一下午贝壳，风很大。"
        val targetGrams = targetText.windowed(2).toSet()
        val overlap = queryGrams.intersect(targetGrams)

        val rounds = JSONArray()
        val timings = mutableListOf<Double>()
        repeat(RETRIEVAL_ROUNDS) {
            val t = System.nanoTime()
            val outcome = retriever.retrieve(query)
            timings.add((System.nanoTime() - t) / 1e6)
            val r = JSONObject()
            r.put("ms", (System.nanoTime() - t) / 1e6)
            r.put("route", outcome.route.name)
            r.put("hits", outcome.hits.size)
            outcome.hits.firstOrNull()?.let { top ->
                r.put("top1_id8", top.eventId.take(8))
                r.put("top1_date", outcome.units[top.eventId]?.date ?: "")
                r.put("top1_score", top.score.toDouble())
                r.put("top1_via", top.via.name)
            }
            rounds.put(r)
        }

        val first = retriever.retrieve(query)
        assertEquals(
            "改述问句的 top-1 必须是那条海边事件（dense 腿存在的理由）",
            lastWednesday.toString(),
            first.units[first.hits.first().eventId]?.date,
        )
        assertEquals(RetrievalPolicy.Via.SEMANTIC, first.hits.first().via)

        val aJson = JSONObject()
        aJson.put("query", query)
        aJson.put("target_text", targetText)
        aJson.put("gram_overlap", JSONArray(overlap))
        aJson.put("backfill_ms", backfillMs)
        aJson.put("backfilled", backfilled)
        aJson.put("rounds", rounds)
        aJson.put("median_ms", median(timings))
        aJson.put("rss_kb_before", rssBefore)
        aJson.put("rss_kb_after", rssKb())
        aJson.put("note", "warmUp 回填可能与本测试并发跑真库回填（同一 OrtSession，读数含生产负载竞争）")

        assertTrue("dense 腿必须给得出命中", first.hits.isNotEmpty())

        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val result = readResult()
        result.put("dense_topk", aJson)
        File(ctx.filesDir, RESULT_FILE).put(result)
    }

    // ── 组 B：异步重嵌（D5）——写路不阻塞、向量随后到场、取消停在块边界 ──

    @Test
    fun writePathReembedAsyncCancellableAndPrunes() = runBlocking {
        requireModelOnDevice()
        val engine = engine()
        val vecIndex = newVecIndex()
        val store = FakeKnowledgeStore()
        val indexer = EmbeddingIndexer(engine, vecIndex, CoroutineScope(Dispatchers.Default))
        val reStore = ReembeddingKnowledgeStore(store, indexer)

        val card = oneEventCard("d1", "2026-11-10", "在海边捡了一下午贝壳。")
        val t0 = System.nanoTime()
        reStore.save(card)
        val saveMs = (System.nanoTime() - t0) / 1e6

        // save 返回的瞬间向量必须还没算完——在就说明写路被嵌入阻塞了（D5 红线）
        assertFalse(
            "save 返回时向量已在场 ⇒ 写路被嵌入阻塞，异步重嵌没生效",
            vecIndex.snapshot().containsKey("e-d1-0"),
        )
        withTimeout(60_000) {
            while (!vecIndex.snapshot().containsKey("e-d1-0")) delay(200)
        }

        // 取消：20 个事件起步，1.2s 后砍——int8 单事件 ~0.5s，砍时必然没跑完
        val bulk = (2..21).map { oneEventCard("b$it", "2026-11-01", "第${it}号的事，在家撸猫看剧。") }
        bulk.forEach { store.save(it) }
        val units = bulk.flatMap { it.toEventUnits() }
        val job = Job()
        val scope = CoroutineScope(Dispatchers.Default + job)
        val worker = scope.launch { indexer.embedUnits(units) }
        delay(1_200)
        worker.cancelAndJoin()
        job.cancel()
        val afterCancel = vecIndex.snapshot().keys.toSet()
        delay(500)
        val settled = vecIndex.snapshot().keys.toSet()
        assertEquals(
            "取消后快照不得再增长（块边界停手，已落盘的不回滚）",
            afterCancel, settled,
        )
        assertTrue(
            "1.2s 不该嵌完 ${units.size + 1} 个事件（int8 读数 ~0.5s/条）——取消太晚或读数漂移",
            settled.size < units.size + 1,
        )

        // 剪孤儿：先确定性落一条向量（单嵌），再用生产替换路径（saveForDate 换掉那一天）造孤儿
        val pr = oneEventCard("pr", "2026-11-02", "傍晚出门散步，绕着小区走了两圈。")
        store.save(pr)
        assertEquals(1, indexer.embedUnits(pr.toEventUnits()))
        store.saveForDate(oneEventCard("pr2", "2026-11-02", "在家躺了一天，哪儿也没去。"))
        indexer.backfillAll(store)
        assertFalse("被替换日事件的孤儿向量必须被回填剪掉", vecIndex.snapshot().containsKey("e-pr-0"))

        val bJson = JSONObject()
        bJson.put("save_ms", saveMs)
        bJson.put("canceled_at_snapshot", afterCancel.size)
        bJson.put("settled_snapshot", settled.size)
        bJson.put("bulk_units", units.size)

        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val result = readResult()
        result.put("async_reembed", bJson)
        File(ctx.filesDir, RESULT_FILE).put(result)
    }

    // ── 种库与杂项 ────────────────────────────────────────

    /** 目标事件在「上周三」，另有 24 天普通日记与一个字面诱饵（「赶海」二字与问句重合）。 */
    private suspend fun seedParaphraseLibrary(store: FakeKnowledgeStore): LocalDate {
        val today = LocalDate.now()
        val lastWednesday = today.minusWeeks(1)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .with(TemporalAdjusters.nextOrSame(DayOfWeek.WEDNESDAY))
        store.save(
            oneEventCard(
                "sea", lastWednesday.toString(),
                "在海边捡了一下午贝壳，风很大。",
            )
        )
        // 字面诱饵：与问句共享「赶海」2-gram——dense 必须把它压在真事件之下
        store.save(oneEventCard("bait", "2026-11-05", "赶海要趁退潮，得先看潮汐表。"))
        var day = today.minusDays(30)
        var n = 0
        while (day < today) {
            if (day != lastWednesday) {
                store.save(oneEventCard("f$n", day.toString(), FILLERS[n % FILLERS.size]))
                n++
            }
            day = day.plusDays(1)
        }
        return lastWednesday
    }

    private fun oneEventCard(id: String, date: String, text: String) = KnowledgeCard(
        id = "card-$id",
        date = date,
        content = text,
        events = listOf(
            KnowledgeEvent(id = "e-$id-0", text = text, tags = emptyList(), occurredAt = 0L),
        ),
    )

    private fun median(xs: List<Double>): Double {
        if (xs.isEmpty()) return -1.0
        val s = xs.sorted()
        return s[s.size / 2]
    }

    private fun File.put(json: JSONObject) = writeText(json.toString(2))

    /** 两个测试方法先后不定，结果文件按组合并而不是互相覆盖。 */
    private fun readResult(): JSONObject {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = File(ctx.filesDir, RESULT_FILE)
        return if (f.exists()) JSONObject(f.readText()) else JSONObject()
    }

    private companion object {
        private const val RETRIEVAL_ROUNDS = 5
        private const val RESULT_FILE = "rag_embedding_e2e.json"

        private val FILLERS = listOf(
            "在家撸猫看剧，效率不高。",
            "工作忙了一天，开了三个会。",
            "楼下新开了一家面馆，味道不错。",
            "傍晚出门散步，绕着小区走了两圈。",
            "午休时读了几十页书。",
            "下雨没出门，在家烤了饼干。",
            "网购的猫条到了，猫很开心。",
            "和同事聚餐，聊到很晚。",
        )
    }
}
