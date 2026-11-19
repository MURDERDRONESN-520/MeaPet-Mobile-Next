package com.meapet.mobile.knowledge

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.meapet.mobile.app.MeaPetApplication
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking

/**
 * 检索端到端真机读数（athena 项 rag-e2e-latency-measure）——测**现状**（回退路：
 * 时间路 + CloudSweepPath），给 rag-threshold-calibration 与 MAX_CANDIDATES=180
 * 核对当基线，不是 dlc-path 的验收。
 *
 * 库是**内存假库**（[FakeStore]，插入序=时序），绝不写用户真库；语义路用**真**
 * CloudSweepPath（AppContainer 的真客户端真 key，key 不落任何日志/JSON）。
 * 三年量级：~1095 天 × 七成出勤 × 1–4 事件 ≈ 2400–3000 事件——足以让
 * CloudSweepPath 的 180 条切片饱和，量出「切片覆盖 vs 全库」的真实比例。
 *
 * 两组问句：
 * - 时间路：「上周三我去了哪儿？」（窗口单日、窗内 2 事件 ≤ top-k ⇒ timeShortCircuit
 *   满分短路，**零网络**）；×5 轮。
 * - 无窗路：「我去海边捡贝壳是哪天来着？」（语义改写型，字面路也有重合）；
 *   ×30 轮记分布（中位/p90）。海事件种在**最近**（上周三），打印机事件种在**最老**
 *   （切片内）——云端切片看不到最近事件这件事会被读数如实暴露。
 */
@RunWith(AndroidJUnit4::class)
class RetrievalE2eLatencyTest {

    /** 内存假库：插入序即返回序（老→新），与真库 rowid 序同形。 */
    private class FakeStore : KnowledgeStore {
        val byId = LinkedHashMap<String, KnowledgeCard>()

        override suspend fun retrievable(): List<KnowledgeCard> =
            byId.values.filter { it.status == CardStatus.ACTIVE }

        override suspend fun all(): List<KnowledgeCard> = byId.values.toList()

        override suspend fun findById(id: String): KnowledgeCard? = byId[id]

        override suspend fun byDate(isoDate: String): KnowledgeCard? =
            byId.values.firstOrNull { it.date == isoDate }

        override suspend fun inDateRange(fromInclusive: String, toInclusive: String): List<KnowledgeCard> =
            byId.values.filter { it.status == CardStatus.ACTIVE && it.date >= fromInclusive && it.date <= toInclusive }
                .sortedBy { it.date }

        override suspend fun save(card: KnowledgeCard) { byId[card.id] = card }

        override suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard? {
            val prev = byDate(card.date)
            byId[card.id] = card
            return prev
        }

        override suspend fun discard(id: String) {
            byId[id]?.let { byId[id] = it.copy(status = CardStatus.DISCARDED) }
        }

        override suspend fun touchEventHit(eventId: String, nowMs: Long) {
            for ((k, card) in byId) {
                if (card.events.any { it.id == eventId }) {
                    byId[k] = card.copy(
                        events = card.events.map {
                            if (it.id == eventId) it.copy(lastHitAt = nowMs, hitCount = it.hitCount + 1) else it
                        },
                    )
                    return
                }
            }
        }

        override suspend fun replaceWith(text: String): List<KnowledgeCard>? = null

        override suspend fun restoreAll(items: List<KnowledgeCard>) { items.forEach { byId[it.id] = it } }

        override suspend fun loadFromDisk() {}

        override suspend fun exportText(): String? = null

        override fun hasCipherStoredData(): Boolean = false
    }

    @Test
    fun e2eLatencyAndVolume() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
            .applicationContext as MeaPetApplication
        val store = FakeStore()
        val lastWednesday = seedLibrary(store)

        // 真 key 真模型：语义路照生产形状拼，库换内存假库——测的是检索编排与云端腿，
        // 不是真库（真库是用户的日记，一页都不许碰）
        val retriever = KnowledgeRetriever(
            repository = store,
            semanticPaths = listOf(
                CloudSweepPath(
                    clientProvider = { app.container.apiClient },
                    modelProvider = { app.container.settingsManager.getModel() },
                ),
            ),
        )

        val result = JSONObject()
        result.put("library", libraryStats(store))

        // ── 组 A：时间路（零网络）───────────────────────────
        val timeQ = "上周三我去了哪儿？"
        val timeTimings = mutableListOf<Double>()
        var timeOutcome: KnowledgeRetriever.Outcome? = null
        repeat(TIME_ROUNDS) {
            val t0 = System.nanoTime()
            val outcome = retriever.retrieve(timeQ)
            timeTimings.add((System.nanoTime() - t0) / 1e6)
            timeOutcome = outcome
        }
        val a = timeOutcome!!
        assertEquals("时间路必须 INJECT", RetrievalPolicy.Route.INJECT, a.route)
        assertTrue("时间路必须有命中", a.hits.isNotEmpty())
        assertTrue("时间路命中必须全走 TIME（短路）", a.hits.all { it.via == RetrievalPolicy.Via.TIME })
        assertEquals("窗内 2 事件 ≤ top-k ⇒ 全取", 2, a.hits.size)
        assertEquals("命中日 = 上周三", lastWednesday.toString(), a.units.values.first().date)
        val aJson = JSONObject()
        aJson.put("question", timeQ)
        aJson.put("rounds_ms", JSONArray(timeTimings))
        aJson.put("route", a.route.name)
        aJson.put("window_label", a.timePhrase ?: "")
        aJson.put("top_hit_date", a.units.values.first().date)
        result.put("time_path", aJson)

        // ── 组 B：无窗路（字面 + 云端逐条翻）────────────────
        val sweepQ = "我去海边捡贝壳是哪天来着？"
        val rounds = JSONArray()
        val sweepTimings = mutableListOf<Double>()
        repeat(SWEEP_ROUNDS) {
            val t0 = System.nanoTime()
            val outcome = retriever.retrieve(sweepQ)
            sweepTimings.add((System.nanoTime() - t0) / 1e6)
            val r = JSONObject()
            r.put("ms", (System.nanoTime() - t0) / 1e6)
            r.put("route", outcome.route.name)
            r.put("hits", outcome.hits.size)
            r.put("lexical", outcome.hits.count { it.via == RetrievalPolicy.Via.LEXICAL })
            r.put("semantic", outcome.hits.count { it.via == RetrievalPolicy.Via.SEMANTIC })
            outcome.hits.firstOrNull()?.let { top ->
                r.put("top1_id8", top.eventId.take(8))
                r.put("top1_date", outcome.units[top.eventId]?.date ?: "")
                r.put("top1_score", top.score.toDouble())
                r.put("top1_via", top.via.name)
            }
            rounds.put(r)
        }
        val bJson = JSONObject()
        bJson.put("question", sweepQ)
        bJson.put("rounds", rounds)
        bJson.put("median_ms", median(sweepTimings))
        bJson.put("p90_ms", percentile(sweepTimings, 0.9))
        result.put("no_window", bJson)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.filesDir, "rag_e2e_latency.json").writeText(result.toString(2))
        println("E2E_RESULT $result")
    }

    // ── 种库 ──────────────────────────────────────────────

    /**
     * 三年量级日记（确定性伪随机，同种子同库）。返回「上周三」的日期（海事件所在日，
     * 与 TimePhraseResolver 的「上周三」同公式：上个 ISO 周的周三）。
     */
    private suspend fun seedLibrary(store: FakeStore): LocalDate {
        val today = LocalDate.now()
        val lastWednesday = today.minusWeeks(1)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .with(TemporalAdjusters.nextOrSame(DayOfWeek.WEDNESDAY))
        val rng = kotlin.random.Random(20261119)

        var day = today.minusDays(1095)
        while (day < today) {
            val iso = day.toString()
            val isLastWednesday = iso == lastWednesday.toString()
            val present = isLastWednesday || rng.nextInt(10) < 7
            if (present) {
                val events = ArrayList<KnowledgeEvent>()
                if (isLastWednesday) {
                    // 海事件日：恰好 2 个事件（≤ top-k，触发 timeShortCircuit 满分短路）
                    events.add(
                        KnowledgeEvent(
                            text = "去了海边，捡了很多贝壳，天气很好。",
                            tags = listOf("海边", "散步"),
                            occurredAt = day.toEpochDay() * 86_400_000L + 10,
                        )
                    )
                    events.add(
                        KnowledgeEvent(
                            text = "晚上吃了海鲜面，主人说下周还去。",
                            tags = listOf("吃饭"),
                            occurredAt = day.toEpochDay() * 86_400_000L + 20,
                        )
                    )
                } else {
                    repeat(1 + rng.nextInt(4)) {
                        events.add(
                            KnowledgeEvent(
                                text = GENERIC_EVENTS[rng.nextInt(GENERIC_EVENTS.size)],
                                tags = listOf(GENERIC_TAGS[rng.nextInt(GENERIC_TAGS.size)]),
                                occurredAt = day.toEpochDay() * 86_400_000L + rng.nextLong(86_400_000L),
                            )
                        )
                    }
                }
                if (iso == oldestIso(today)) {
                    // 最老一天的打印机事件：云端 180 条切片（按插入序=时序取前 180）
                    // 一定看得见它——它是切片覆盖的阳性对照
                    events.add(
                        KnowledgeEvent(
                            text = "办公室的打印机坏了，修了一下午。",
                            tags = listOf("工作", "打印机"),
                            occurredAt = day.toEpochDay() * 86_400_000L + 5,
                        )
                    )
                }
                store.save(
                    KnowledgeCard(
                        id = "card-$iso",
                        date = iso,
                        content = events.joinToString("。") { it.text } + "。",
                        events = events,
                    )
                )
            }
            day = day.plusDays(1)
        }
        return lastWednesday
    }

    private fun oldestIso(today: LocalDate): String = today.minusDays(1095).toString()

    /** 全库与切片的体量（CloudSweepPath 的 listing 公式照抄，量 prompt 字符量）。 */
    private suspend fun libraryStats(store: FakeStore): JSONObject {
        val units = store.retrievable().flatMap { it.toEventUnits() }
        val batch = units.take(180)
        val listing = batch.joinToString("\n") { unit ->
            "${unit.id.take(8)} | ${unit.date} | " + unit.content.take(40)
        }
        val stats = JSONObject()
        stats.put("cards", store.retrievable().size)
        stats.put("events", units.size)
        stats.put("sweep_batch", batch.size)
        stats.put("listing_chars", listing.length)
        stats.put("sweep_snippet_len", 40)
        stats.put("sweep_max_tokens", 300)
        return stats
    }

    private fun median(xs: List<Double>): Double = percentile(xs, 0.5)

    private fun percentile(xs: List<Double>, p: Double): Double {
        if (xs.isEmpty()) return -1.0
        val sorted = xs.sorted()
        val idx = ((sorted.size - 1) * p).toInt()
        return sorted[idx]
    }

    private companion object {
        private const val TIME_ROUNDS = 5
        private const val SWEEP_ROUNDS = 30

        private val GENERIC_EVENTS = listOf(
            "在家撸猫看剧，效率不高。",
            "工作忙了一天，开了三个会。",
            "楼下新开了一家面馆，味道不错。",
            "傍晚出门散步，绕着小区走了两圈。",
            "午休时读了几十页书。",
            "帮主人收拾了衣柜，翻出不少旧东西。",
            "下雨没出门，在家烤了饼干。",
            "网购的猫条到了，猫很开心。",
            "和同事聚餐，聊到很晚。",
            "修好了书房那盏晃悠的台灯。",
        )

        private val GENERIC_TAGS = listOf("家", "工作", "吃饭", "散步", "购物", "休息")
    }
}
