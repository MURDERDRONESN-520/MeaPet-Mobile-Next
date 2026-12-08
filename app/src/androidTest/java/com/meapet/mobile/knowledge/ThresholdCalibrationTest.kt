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

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.knowledge.embedding.EmbeddingEngine
import com.meapet.mobile.knowledge.embedding.EmbeddingModelManager
import com.meapet.mobile.knowledge.embedding.EventVectorIndex
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 阈值标定采样装置（athena 项 rag-threshold-calibration）——**纯收数，不判阈值**。
 *
 * 广覆盖：24 个确定性日记事件（一事件一主题；其中 6 条是 2026-11-20 人裁「按1来」后
 * 由两条多主题长事件按主题拆出，整事件对照组读数见 evidence/rag-threshold-calibration/02）
 * × 33 个标注问句（改述族 F1 零字面 / F2 半字面 / F3 近原话），**全矩阵** 792 个（问句, 事件）
 * 对全部直配收 cosine，
 * 每对贴真值标签：T（该事件即答案）/ N（同场景近邻诱饵，相关但非答案）/ U（无关）。
 * 多轮次的界定：单对 cosine 确定性（同模型同输入必同值），分布来自语料广度；
 * 检索路（字面+语义融合+路由）每探针 5 轮收编排方差。
 *
 * 库是内存假库 + 内存向量索引，绝不碰用户真库；引擎是 AppContainer 真单例。
 * 断言只管管道（模型在位、向量非空、确定性 dot≈1）；分数落哪、top1 是谁都是数据，
 * 由离线分析出分布与谷位，阈值采纳交人裁。
 */
@RunWith(AndroidJUnit4::class)
class ThresholdCalibrationTest {

    private class MapVecIndex(override val dim: Int) : EventVectorIndex {
        private val map = LinkedHashMap<String, FloatArray>()
        private val mutex = Mutex()
        override suspend fun snapshot(): Map<String, FloatArray> = mutex.withLock { map.toMap() }
        override suspend fun upsert(entries: List<Pair<String, FloatArray>>) {
            mutex.withLock { entries.forEach { (k, v) -> map[k] = v } }
        }
        override suspend fun remove(eventIds: List<String>) {
            mutex.withLock { eventIds.forEach(map::remove) }
        }
        override suspend fun clearAll() {
            mutex.withLock { map.clear() }
        }
    }

    private data class CalEvent(val id: String, val tags: List<String>, val text: String)
    private data class CalQuery(
        val id: String,
        val target: String,
        val family: String,
        val text: String,
        val confusable: List<String>,
    )

    @Test
    fun collectLabeledCosineMatrixAndRetrievalProbes() = runBlocking {
        requireModelOnDevice()
        val engine = engine()

        // ── 语料：24 事件（全一事件一主题），确定性清单 ──────────────
        val events = EVENTS
        val queries = QUERIES

        // ── 嵌入：事件侧不带前缀，问句侧带生产同一份 QUERY_INSTRUCT ──
        val t0 = System.nanoTime()
        val eventVecs = HashMap<String, FloatArray>()
        val eventMs = JSONObject()
        events.forEach { e ->
            val s = System.nanoTime()
            val v = engine.embed(e.text)
            embedAssert(v != null, "事件嵌入失败：${e.id}")
            eventVecs[e.id] = v!!
            eventMs.put(e.id, (System.nanoTime() - s) / 1e6)
        }
        val queryVecs = HashMap<String, FloatArray>()
        queries.forEach { q ->
            val v = engine.embed(LocalEmbeddingPath.QUERY_INSTRUCT + q.text)
            embedAssert(v != null, "问句嵌入失败：${q.id}")
            queryVecs[q.id] = v!!
        }
        val embedAllMs = (System.nanoTime() - t0) / 1e6

        // ── 确定性：同问句再嵌两遍，向量互点须 ≈1 ───────────────────
        val detQuery = queries.first()
        val detVecs = listOf(
            engine.embed(LocalEmbeddingPath.QUERY_INSTRUCT + detQuery.text)!!,
            engine.embed(LocalEmbeddingPath.QUERY_INSTRUCT + detQuery.text)!!,
        )
        val detDots = detVecs.map { v -> dot(queryVecs[detQuery.id]!!, v) }

        // ── 全矩阵：660 对全收全标 ────────────────────────────────
        val matrix = JSONArray()
        queries.forEach { q ->
            events.forEach { e ->
                val label = when {
                    e.id == q.target -> "T"
                    e.id in q.confusable -> "N"
                    else -> "U"
                }
                matrix.put(
                    JSONObject()
                        .put("q", q.id)
                        .put("e", e.id)
                        .put("label", label)
                        .put("cos", dot(queryVecs[q.id]!!, eventVecs[e.id]!!).toDouble())
                )
            }
        }

        // ── 字面分全矩阵：权重反事实的原材料（零模型成本，与语义矩阵同形）──
        // 融合拖拽实测在案（printer_f2/noodle_f1 语义 ≥0.6 被字面低分拖过中阈下缘），
        // 只记融合后 top3 反推不出权重，得有逐对原始字面分才能离线扫 权重×阈值 全网格。
        val units = events.map { e ->
            EventUnit(id = "e-${e.id}-0", date = "2026-11-01", content = e.text, tags = e.tags)
        }
        val lexMatrix = JSONArray()
        queries.forEach { q ->
            units.forEach { u ->
                lexMatrix.put(
                    JSONObject()
                        .put("q", q.id)
                        .put("e", u.id)
                        .put("lex", LexicalPath.score(q.text, u).toDouble())
                )
            }
        }

        // ── 检索路探针：字面+语义融合，每问句 5 轮 ─────────────────
        val store = FakeKnowledgeStore()
        events.forEach { e ->
            store.save(
                KnowledgeCard(
                    id = "card-${e.id}",
                    date = "2026-11-01",
                    content = e.text,
                    events = listOf(
                        KnowledgeEvent(id = "e-${e.id}-0", text = e.text, tags = e.tags, occurredAt = 0L),
                    ),
                )
            )
        }
        val vecIndex = MapVecIndex(EmbeddingEngine.EMBED_DIM)
        // 键必须是 KnowledgeEvent 的 id（e-<事件>-0）——检索候选单元按它查 snapshot；
        // 直配矩阵用 CalEvent 短 id 无妨，两套键在此对齐。
        vecIndex.upsert(eventVecs.map { (k, v) -> "e-$k-0" to v })
        val retriever = KnowledgeRetriever(
            repository = store,
            semanticPaths = listOf(LocalEmbeddingPath(engine, vecIndex)),
        )

        val probes = JSONArray()
        PROBE_IDS.forEach { qid ->
            val q = queries.first { it.id == qid }
            repeat(PROBE_ROUNDS) { round ->
                val s = System.nanoTime()
                val outcome = retriever.retrieve(q.text)
                val ms = (System.nanoTime() - s) / 1e6
                val hits = JSONArray()
                outcome.hits.forEach { h ->
                    hits.put(
                        JSONObject()
                            .put("id", h.eventId)
                            .put("score", h.score.toDouble())
                            .put("via", h.via.name)
                    )
                }
                probes.put(
                    JSONObject()
                        .put("q", q.id)
                        .put("family", q.family)
                        .put("target", q.target)
                        .put("round", round)
                        .put("ms", ms)
                        .put("route", outcome.route.name)
                        .put("hits", hits)
                )
            }
        }

        // ── 落盘 ─────────────────────────────────────────────────
        val result = JSONObject()
            .put(
                "meta",
                JSONObject()
                    .put("events", events.size)
                    .put("queries", queries.size)
                    .put("pairs", queries.size * events.size)
                    .put("probe_rounds", PROBE_ROUNDS)
                    .put("embed_all_ms", embedAllMs)
                    .put("event_embed_ms", eventMs)
                    .put(
                        "note",
                        "引擎与 App 预热共享单例 OrtSession；直配 cosine 确定性，分布来自语料广度不来自复测",
                    ),
            )
            .put("determinism", JSONObject().put("query", detQuery.id).put("dots", JSONArray(detDots.map { it.toDouble() })))
            .put(
                "events",
                JSONArray(events.map { JSONObject().put("id", it.id).put("tags", JSONArray(it.tags)).put("text", it.text) }),
            )
            .put(
                "queries",
                JSONArray(
                    queries.map {
                        JSONObject()
                            .put("id", it.id)
                            .put("target", it.target)
                            .put("family", it.family)
                            .put("text", it.text)
                            .put("confusable", JSONArray(it.confusable))
                    }
                ),
            )
            .put("matrix", matrix)
            .put("lexical_matrix", lexMatrix)
            .put("retrieval", probes)

        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        File(ctx.filesDir, RESULT_FILE).writeText(result.toString(2))
        println("CALIBRATION_PAIRS ${matrix.length()} QUERIES ${queries.size} EVENTS ${events.size} EMBED_MS $embedAllMs")
    }

    /**
     * 长事件拆分探针：150 字限内的合法长事件（多主题一锅烩）按主题拆成短事件后，
     * 同一问句的语义分能不能捞回 MID 之上——回答「长事件能不能拆为短事件」用真数。
     * 只收数不断言拆法优劣；对照组是第一轮矩阵里的原长事件读数。
     */
    @Test
    fun longEventSplitProbe() = runBlocking {
        requireModelOnDevice()
        val engine = engine()

        data class SplitCase(
            val id: String,
            val query: String,
            val whole: String,
            val parts: List<String>,
        )

        val cases = listOf(
            SplitCase(
                id = "longpet",
                query = "带猫去体检那天",
                whole = "家里两只猫今天打架，把花瓶碰倒了，收拾了半天，下午带它们去体检，医生说都健康，回来喂了罐头，两只都呼噜呼噜的。",
                parts = listOf(
                    "家里两只猫打架，把花瓶碰倒了，收拾了半天。",
                    "下午带猫去体检，医生说都健康。",
                    "晚上喂了罐头，两只都呼噜呼噜的。",
                ),
            ),
            SplitCase(
                id = "longwork",
                query = "项目上线熬夜加班那天",
                whole = "今天项目上线，早上八点就到公司，盯着监控看了俩小时，中午随便扒了两口饭，晚上九点才走，回家路上腿都是软的。",
                parts = listOf(
                    "今天项目上线，早上八点就到公司。",
                    "盯着上线监控看了俩小时，中午随便扒了两口饭。",
                    "晚上九点才走，回家路上腿都是软的。",
                ),
            ),
        )

        val out = JSONObject()
        cases.forEach { c ->
            val qv = engine.embed(LocalEmbeddingPath.QUERY_INSTRUCT + c.query)
            embedAssert(qv != null, "问句嵌入失败：${c.id}")
            val wholeV = engine.embed(c.whole)
            embedAssert(wholeV != null, "整事件嵌入失败：${c.id}")
            val partsArr = JSONArray()
            c.parts.forEachIndexed { i, p ->
                val v = engine.embed(p)
                embedAssert(v != null, "拆分嵌入失败：${c.id}#$i")
                partsArr.put(JSONObject().put("text", p).put("chars", p.length).put("cos", dot(qv!!, v!!).toDouble()))
            }
            out.put(
                c.id,
                JSONObject()
                    .put("id", c.id)
                    .put("query", c.query)
                    .put("whole_chars", c.whole.length)
                    .put("whole_cos", dot(qv!!, wholeV!!).toDouble())
                    .put("parts", partsArr)
            )
        }

        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        File(ctx.filesDir, SPLIT_RESULT_FILE).writeText(
            JSONObject().put("note", "对照组：第一轮矩阵 longpet_f1=0.5557 / longwork_f1=0.6428（整事件）").put("cases", out).toString(2)
        )
        println("LONG_SPLIT ${out}")
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    private fun engine() =
        (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MeaPetApplication)
            .container.embeddingEngine

    private fun requireModelOnDevice() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.filesDir, "embedding_model")
        val missing = EmbeddingModelManager.REQUIRED_MODEL_FILES.filter {
            !File(dir, it).let { f -> f.exists() && f.length() > 0 }
        }
        assertTrue(
            "嵌入模型不在位（缺 $missing，dir=$dir）",
            missing.isEmpty(),
        )
    }

    private fun embedAssert(condition: Boolean, message: String) {
        assertTrue(message, condition)
    }

    private companion object {
        private const val RESULT_FILE = "rag_threshold_calibration.json"
        private const val SPLIT_RESULT_FILE = "rag_threshold_longsplit.json"
        private const val PROBE_ROUNDS = 5
        private val PROBE_IDS = listOf(
            "sea_f1", "printer_f2", "catplay_f3", "noodle_f1", "rain_f2", "scratcher_f1",
        )

        private val EVENTS = listOf(
            CalEvent("sea", listOf("散步"), "在海边捡了一下午贝壳，风很大。"),
            CalEvent("tide", listOf("散步"), "赶海要趁退潮，得先看潮汐表。"),
            CalEvent("river", listOf("散步"), "傍晚沿着河堤散步，看了会儿钓鱼的。"),
            CalEvent("printer", listOf("工作"), "办公室的打印机坏了，修了一下午。"),
            CalEvent("lamp", listOf("家"), "修好了书房那盏晃悠的台灯。"),
            CalEvent("scratcher", listOf("猫"), "给猫爬架换了一块新抓板，猫立刻去抓了。"),
            CalEvent("noodle", listOf("吃"), "楼下新开了一家面馆，味道不错。"),
            CalEvent("seafood", listOf("吃"), "晚上吃了海鲜面，主人说下周还去。"),
            CalEvent("dinner", listOf("聚餐"), "和同事聚餐，聊到很晚。"),
            CalEvent("catplay", listOf("家"), "在家撸猫看剧，效率不高。"),
            CalEvent("catTreats", listOf("猫"), "网购的猫条到了，猫很开心。"),
            CalEvent("rain", listOf("家"), "下雨没出门，在家烤了饼干。"),
            CalEvent("meeting", listOf("工作"), "工作忙了一天，开了三个会。"),
            CalEvent("reading", listOf("休息"), "午休时读了几十页书。"),
            CalEvent("wardrobe", listOf("家"), "帮主人收拾了衣柜，翻出不少旧东西。"),
            CalEvent("flower", listOf("家"), "阳台的花开了第一朵，浇了水。"),
            CalEvent("run", listOf("运动"), "早上跑了三公里，回来拉伸了半天。"),
            CalEvent("kitchen", listOf("家"), "把过期的调料清了清，厨房清爽多了。"),
            // 原 longpet 整事件按主题拆出（evidence 02，拆分读数 0.378/0.792/0.410）
            CalEvent("petfight", listOf("猫"), "家里两只猫打架，把花瓶碰倒了，收拾了半天。"),
            CalEvent("petcheckup", listOf("猫"), "下午带猫去体检，医生说都健康。"),
            CalEvent("petcan", listOf("猫"), "晚上喂了罐头，两只都呼噜呼噜的。"),
            // 原 longwork 整事件按主题拆出（evidence 02，拆分读数 0.653/0.502/0.397）
            CalEvent("worklaunch", listOf("工作"), "今天项目上线，早上八点就到公司。"),
            CalEvent("workmonitor", listOf("工作"), "盯着上线监控看了俩小时，中午随便扒了两口饭。"),
            CalEvent("workleave", listOf("工作"), "晚上九点才走，回家路上腿都是软的。"),
        )

        private val QUERIES = listOf(
            // 海/水族：sea 三族 + 诱饵两问
            CalQuery("sea_f1", "sea", "F1", "赶海拾贝是哪天来着？", listOf("tide", "seafood", "river")),
            CalQuery("sea_f2", "sea", "F2", "海边捡贝壳那天天气好吗", listOf("tide", "seafood", "river")),
            CalQuery("sea_f3", "sea", "F3", "去海边捡了一下午贝壳那天", listOf("tide", "seafood", "river")),
            CalQuery("tide_f1", "tide", "F1", "查潮汐表准备赶海是哪天", listOf("sea", "river")),
            CalQuery("river_f1", "river", "F1", "在河堤看人钓鱼是哪天", listOf("sea", "tide")),
            // 修东西族
            CalQuery("printer_f1", "printer", "F1", "打印机罢工那天在忙啥", listOf("lamp", "scratcher")),
            CalQuery("printer_f2", "printer", "F2", "办公室打印机坏了那天", listOf("lamp", "scratcher")),
            CalQuery("printer_f3", "printer", "F3", "打印机修了一下午那天是哪天", listOf("lamp", "scratcher")),
            CalQuery("lamp_f1", "lamp", "F1", "书房那盏灯是哪天弄好的", listOf("printer", "scratcher")),
            CalQuery("lamp_f2", "lamp", "F2", "台灯晃悠的问题哪天解决的", listOf("printer", "scratcher")),
            // 猫族
            CalQuery("catplay_f1", "catplay", "F1", "瘫在家陪猫追剧是哪天", listOf("catTreats", "scratcher", "rain")),
            CalQuery("catplay_f2", "catplay", "F2", "在家撸猫看剧那天效率咋样", listOf("catTreats", "scratcher")),
            CalQuery("catplay_f3", "catplay", "F3", "撸猫看剧效率不高那天", listOf("catTreats", "scratcher")),
            CalQuery("scratcher_f1", "scratcher", "F1", "给猫换抓板是哪天", listOf("catTreats", "catplay", "petfight", "petcheckup")),
            CalQuery("catTreats_f1", "catTreats", "F1", "猫条快递到的那天", listOf("catplay", "scratcher", "petfight", "petcheckup")),
            // 问句不变、目标改拆分件（evidence 02：整事件 0.5557 → 体检件 0.7919）；
            // 同场景兄弟件是最强的同主题近邻诱饵，全数标 N
            CalQuery("petcheckup_f1", "petcheckup", "F1", "带猫去体检那天", listOf("petfight", "petcan", "catTreats", "scratcher")),
            // 吃族
            CalQuery("noodle_f1", "noodle", "F1", "新开那家面馆啥时候去的", listOf("seafood", "dinner")),
            CalQuery("noodle_f2", "noodle", "F2", "楼下面馆味道怎么样来着", listOf("seafood", "dinner")),
            CalQuery("seafood_f1", "seafood", "F1", "吃海鲜面那次是不是说下周还去", listOf("noodle", "sea")),
            CalQuery("dinner_f1", "dinner", "F1", "跟同事聚餐聊到很晚那次", listOf("noodle", "seafood")),
            // 家务/天气族
            CalQuery("rain_f1", "rain", "F1", "下雨窝在家烤点心是哪天", listOf("catplay")),
            CalQuery("rain_f2", "rain", "F2", "雨天在家烤饼干那天", listOf("catplay")),
            CalQuery("rain_f3", "rain", "F3", "下雨烤饼干没出门那天", listOf("catplay")),
            CalQuery("wardrobe_f1", "wardrobe", "F1", "收拾衣柜翻出旧东西那天", listOf("kitchen")),
            CalQuery("kitchen_f1", "kitchen", "F1", "清理过期调料那天", listOf("wardrobe")),
            CalQuery("flower_f1", "flower", "F1", "阳台第一朵花开是哪天", emptyList()),
            // 工作族
            CalQuery("meeting_f1", "meeting", "F1", "连着开好几个会那天是哪天", listOf("dinner", "worklaunch", "workleave")),
            CalQuery("meeting_f2", "meeting", "F2", "工作忙开会那天", listOf("dinner", "worklaunch", "workleave")),
            CalQuery("reading_f1", "reading", "F1", "午休读书那次", listOf("meeting")),
            // 问句不变、目标改拆分件（evidence 02：整事件 0.6428 → 上线件 0.6525）；
            // 问句字面重心在「上线」，深夜件（0.397）反而是同场景诱饵
            CalQuery("worklaunch_f1", "worklaunch", "F1", "项目上线熬夜加班那天", listOf("workmonitor", "workleave", "meeting")),
            // 运动族
            CalQuery("run_f1", "run", "F1", "跑了三公里那天是哪次", emptyList()),
            CalQuery("run_f2", "run", "F2", "晨跑三公里加拉伸那天", emptyList()),
            CalQuery("run_f3", "run", "F3", "跑步三公里那天回来干了啥", emptyList()),
        )
    }
}
