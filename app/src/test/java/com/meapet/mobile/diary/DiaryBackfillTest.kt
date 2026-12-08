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

package com.meapet.mobile.diary

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeRepository
import java.net.ConnectException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.assertNull

/**
 * 日切补记触发器的 JVM 单测：collector 与 generator 都走真实现（会话历史在内存、
 * HTTP 走 [FakeHttpClientEngine]），按请求体里的「日期：」行分流响应——
 * 区间拆日、空日预制、断点续补这些裁定必须穿过真路径才有证据力。
 */
class DiaryBackfillTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 11, 18)
    private val yesterday = today.minusDays(1)

    private fun ts(day: LocalDate, hour: Int) =
        day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    /** 真会话历史：[withChat] 各天两条消息，其余天无素材。 */
    private fun collectorWith(vararg withChat: LocalDate): DiaryMaterialCollector {
        val manager = ConversationManager()
        withChat.forEach { day ->
            manager.addMessage(
                ChatMessage(role = ChatRole.user, content = "${day}和主人去了海边", timestamp = ts(day, 10)),
            )
            manager.addMessage(
                ChatMessage(role = ChatRole.assistant, content = "开心！", timestamp = ts(day, 11)),
            )
        }
        return DiaryMaterialCollector(manager, memoryStore = null, zone = zone)
    }

    private fun fakeChatResponse(assistantContent: String): String {
        val obj: JsonObject = buildJsonObject {
            putJsonArray("choices") {
                addJsonObject {
                    putJsonObject("message") { put("content", assistantContent) }
                }
            }
        }
        return Json.encodeToString(JsonObject.serializer(), obj)
    }

    private fun diaryJson(prose: String) =
        """{"content":"$prose","summary":"一行","events":[{"text":"${prose}事件","time":"12:00","tags":[]}]}"""

    /** 按请求体里的「日期：yyyy-MM-dd」分流：[answers] 之外的日期回网络错误。 */
    private fun handler(answers: Map<String, String>): suspend (com.meapet.mobile.client.HttpRequest) -> HttpResponse =
        { request ->
            val body = (request.body as RequestBody.Json).content
            val date = Regex("日期：(\\d{4}-\\d{2}-\\d{2})").find(body)?.groupValues?.get(1)
            val answer = answers[date] ?: throw ConnectException("未排班的日期：$date")
            HttpResponse(200, fakeChatResponse(answer).encodeToByteArray(), "application/json")
        }

    private fun backfill(
        repo: KnowledgeRepository,
        collector: DiaryMaterialCollector,
        handler: suspend (com.meapet.mobile.client.HttpRequest) -> HttpResponse,
        acked: () -> Boolean = { true },
        onAffectionDelta: suspend (Int) -> Unit = {},
    ): Pair<DiaryBackfill, FakeHttpClientEngine> {
        val engine = FakeHttpClientEngine(handler)
        val client = OpenAiCompatibleClient(
            apiKey = "k", baseUrl = "https://example.com/v1",
            text = { res, _ -> "«R$res»" }, engine = engine,
        )
        val generator = DiaryGenerator(
            clientProvider = { client },
            modelProvider = { "chat-model" },
            acked = acked,
            zone = zone,
        )
        return DiaryBackfill(collector, generator, repo, onAffectionDelta = onAffectionDelta, today = { today }) to engine
    }

    private fun anchorCard(date: String) = KnowledgeCard(
        id = "anchor-$date", date = date, content = "锚点",
        events = listOf(KnowledgeEvent(id = "e-$date", text = "锚点")),
    )

    @Test
    fun upToDateLibraryIsIdleWithoutRequests() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(anchorCard("2026-11-10"))
        repo.save(anchorCard(yesterday.toString()))
        val (backfill, engine) = backfill(repo, collectorWith(), handler(mapOf()))
        assertIs<DiaryBackfillOutcome.Idle>(backfill.run())
        assertEquals(0, engine.requests.size, "锚点已到昨天：日常打开无事可做")
    }

    @Test
    fun intervalSplitsPerDayOneContentPlusIdlePrefabs() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        // 锚点 11-14：区间 = 11-15（无素材→预制）、11-16（有素材→生成）、11-17（无素材→预制）
        repo.save(anchorCard("2026-11-14"))
        val (backfill, engine) = backfill(
            repo, collectorWith(LocalDate.of(2026, 11, 16)),
            handler(mapOf("2026-11-16" to diaryJson("那天主人带我去了海边"))),
        )
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(listOf("2026-11-15", "2026-11-16", "2026-11-17"), done.days.map { it.toString() })
        assertEquals(1, engine.requests.size, "只有有素材的一天花 API")

        val idleBefore = repo.byDate("2026-11-15")!!
        assertEquals("今日无事。", idleBefore.content)
        assertEquals("无事", idleBefore.events.single().text, "检索面不许空：无事件的天投影不出任何单元")

        val generated = repo.byDate("2026-11-16")!!
        assertEquals("那天主人带我去了海边", generated.content)
        assertEquals(4, repo.all().size, "锚点 1 条 + 补 3 天，一天一条不多不少")
    }

    /** 首开强等待（人裁 2026-11-21）的进度源：先报总窗，再逐天报完成数；
     *  有素材日的请求出发前多报一次 writingDay（「等API」就算一个状态，人裁 2026-11-21）。 */
    @Test
    fun generatedAffectionFlowsToConservationCallback() = runTest {
        // 守恒（人裁 2026-11-26）：补记生成的 b 同步到当前值 a——只回调有素材日的 b，
        // 空档预制卡的 b=0 不触发（避免无意义写入）。
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(anchorCard("2026-11-15"))
        val deltas = mutableListOf<Int>()
        val withB = """{"content":"看海很开心","summary":"看海","tone":"POSITIVE","affection":3,"events":[{"text":"看海","time":"12:00","tags":[]}]}"""
        val (backfill, _) = backfill(
            repo, collectorWith(LocalDate.of(2026, 11, 16)),
            handler(mapOf("2026-11-16" to withB)),
            onAffectionDelta = { deltas += it },
        )
        assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertTrue(deltas == listOf(3), "只有有素材日的 b=3 计入，空档日 b=0 不回调：实际 $deltas")
    }

    @Test
    fun progressReportsWindowThenPerDayCompletion() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(anchorCard("2026-11-14"))
        val (backfill, engine) = backfill(
            repo, collectorWith(LocalDate.of(2026, 11, 16)),
            handler(mapOf("2026-11-16" to diaryJson("那天主人带我去了海边"))),
        )
        val materialDay = LocalDate.of(2026, 11, 16)
        val progress = mutableListOf<Triple<Int, Int, LocalDate?>>()
        assertIs<DiaryBackfillOutcome.Done>(
            backfill.run(onProgress = { done, total, writing ->
                progress.add(Triple(done, total, writing))
            }),
        )
        assertEquals(
            listOf(
                Triple(0, 3, null), // 总窗起点
                Triple(1, 3, null), // 11-15 预制完成
                Triple(1, 3, materialDay), // 11-16 请求出发前：「正在写这天」
                Triple(2, 3, null), // 11-16 完成
                Triple(3, 3, null), // 11-17 预制完成
            ),
            progress,
            "总窗 3 天：起点 + 预制完成 + API 日出发前报「正在写」+ 逐天完成",
        )
        assertEquals(1, engine.requests.size, "进度回调不改变生成节奏")
    }

    /** 空库 = 只此一次的初始化（人裁 2026-11-16）：从最早有素材的那天补到昨天，不设上限。 */
    @Test
    fun emptyLibraryInitializesFromEarliestMaterialDayUncapped() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        val (backfill, engine) = backfill(
            repo, collectorWith(LocalDate.of(2026, 11, 1)),
            handler(mapOf("2026-11-01" to diaryJson("最早那天去了海边"))),
        )
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(17, done.days.size, "11-01..11-17 一次补齐：上百个请求是一次性成本，不是常态")
        assertEquals(1, engine.requests.size, "只有最早有素材的一天花 API")
        assertEquals("最早那天去了海边", repo.byDate("2026-11-01")?.content)
        assertEquals("今日无事。", repo.byDate("2026-11-17")?.content)
        assertEquals("今日无事。", repo.byDate("2026-11-08")?.content, "中间的空日也一条不落")
    }

    /** 全新安装、毫无素材：起点收在昨天本身，预制一条「无事」把日切节奏立起来。 */
    @Test
    fun emptyLibraryWithNoMaterialStillAnchorsYesterday() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        val (backfill, engine) = backfill(repo, collectorWith(), handler(mapOf()))
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(listOf(yesterday), done.days)
        assertEquals(0, engine.requests.size, "全空素材不花一次 API")
        assertEquals("今日无事。", repo.byDate(yesterday.toString())?.content)
    }

    /** 首次安装当天就聊（素材最早是今天）：今天的事明天补，锚点从昨天的「无事」立起。 */
    @Test
    fun emptyLibraryWithOnlyTodayMaterialAnchorsYesterday() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        val (backfill, engine) = backfill(repo, collectorWith(today), handler(mapOf()))
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(listOf(yesterday), done.days)
        assertEquals(0, engine.requests.size, "今天不在区间里：今天不记")
        // 只断返回值不够：起点误收成今天就满窗，返回值仍可能对。直接查落盘面。
        assertNull(repo.byDate(today.toString()), "今天不许落任何卡（不变量：今天永不由补记生成）")
    }

    // ── 专项：DiaryBackfill 任何情况下都不生成今天（不变量，人裁 2026-11-22） ──────────
    // 不变量＝「落盘日期 max < today」。窗口右端（yesterday）是第一道闸，起点上限（coerceAtMost）
    // 是第二道；下面的用例分别把两道闸的输入推到今天、推到未来，再把「今天有卡」这个结果钉死。
    // 单靠 :emptyLibraryWithOnlyTodayMaterialAnchorsYesterday 的原断言测不到起点误收：
    // 起点若算成今天，素材恰在今天仍会落 [yesterday]，返回值一模一样。

    /** [A] 右端：今天有素材也不进窗、不发请求、不落卡。昨天的照写，今天/未来的 empt。 */
    @Test
    fun todayMaterialNeverEntersWindow() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        // 空库初始化，素材 = 昨天 + 今天（今天在窗的严格右外侧）
        val (backfill, engine) = backfill(
            repo,
            collectorWith(yesterday, today),
            handler(mapOf(yesterday.toString() to diaryJson("昨天的海边"))),
        )
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(listOf(yesterday), done.days)
        assertEquals(1, engine.requests.size, "只有昨天一天发请求；今天不花 API")
        assertNull(repo.byDate(today.toString()), "今天不许落卡")
        assertNull(repo.byDate(today.plusDays(1).toString()), "未来不许落卡")
        assertEquals("昨天的海边", repo.byDate(yesterday.toString())?.content)
    }

    /**
     * [B] 起点上沿：素材只有今天、昨天一无所获时，窗左端只能落在昨天（补一条「无事」锚），
     * 不许被抬到今天。
     *
     * 与 [A] 的区别：[A] 里昨天的素材把窗左端天然定在昨天，夹子挨不着；[B] 刻意让昨天空着，
     * 断言才真正落在起点值上。
     *
     * 变异记录（真做过）：coerceAtMost(yesterday)→coerceAtMost(today()) 时仅此条红；
     * 整句夹子删掉时此条不红，由 [emptyLibraryWithOnlyTodayMaterialAnchorsYesterday]
     * 经「start > yesterday 回 Idle」接手。两道叠加才钉死「窗外永远不含今天」。
     */
    @Test
    fun onlyTodayMaterialClampsWindowStartToYesterday() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        val (backfill, engine) = backfill(repo, collectorWith(today), handler(mapOf()))
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(yesterday, done.days.first(), "窗左端只能是昨天：昨天的素材为空也得有一条")
        assertEquals(yesterday, done.days.last(), "窗右端同样是昨天")
        assertEquals(0, engine.requests.size, "今天有素材也不为此花 API：今天不进窗")
        assertNull(repo.byDate(today.toString()), "今天不许落卡")
        assertEquals("今日无事。", repo.byDate(yesterday.toString())?.content, "昨天的空素材走预制「无事」")
    }

    /**
     * [B2] 下沿：素材最早若在 9 天前，补记就从那天起逐日铺满到昨天（10 天，3 天有素材、
     * 7 天预制）。这条钉的是「夹子只压上沿、不设下界」，防有人把它当成「最近 7 天」的窗口
     * （7 天窗旧案早已被否，见类注释）。
     *
     * 今天也给一份素材：今天必须被挡在窗外。若实现把右端推到今天，今天会落一张，
     * `repo.all().size` 变 11、`done.days` 末尾变今天，本条即红——这是「今天」的负票，
     * 与 [A] 的正票合起来才叫双向。
     */
    @Test
    fun earliestMaterialNotWeekCapped() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        val start = yesterday.minusDays(9)
        val otherMaterialDay = start.plusDays(2)
        val (backfill, engine) = backfill(
            repo,
            collectorWith(start, otherMaterialDay, today),
            handler(
                mapOf(
                    start.toString() to diaryJson("九日前的海边"),
                    otherMaterialDay.toString() to diaryJson("七日前也是海"),
                    today.toString() to diaryJson("今天不该出现"),
                ),
            ),
        )
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(2, engine.requests.size, "两个有素材日各一次请求；今天有素材也不发")
        assertEquals(start, done.days.first(), "左端＝最早素材日，不截在 7 天前")
        assertEquals(yesterday, done.days.last(), "右端是昨天，不是今天")
        assertEquals(10, done.days.size, "9 天前..昨天逐日铺满共 10 天")
        assertEquals("七日前也是海", repo.byDate(otherMaterialDay.toString())?.content)
        assertEquals("今日无事。", repo.byDate(start.plusDays(1).toString())?.content, "有素材日之间空的日子预制「无事」")
        assertNull(repo.byDate(today.toString()), "今天有素材也不许落卡")
    }

    @Test
    fun unackedRunAbortsWholeIntervalThenResumesAfterConfirm() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        var acked = false
        val (backfill, engine) = backfill(
            repo, collectorWith(LocalDate.of(2026, 11, 16)),
            handler(mapOf("2026-11-16" to diaryJson("好了"))),
            acked = { acked },
        )

        // 空库初始化的起点就是第一个有素材的日子：第一跑一步都没走成，一条记录都不落
        assertIs<DiaryBackfillOutcome.NeedsAck>(backfill.run())
        assertEquals(0, engine.requests.size, "闸在生成器：整个区间一个请求都没发")
        assertEquals(0, repo.all().size)

        acked = true
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(listOf("2026-11-16", "2026-11-17"), done.days.map { it.toString() })
        assertEquals(1, engine.requests.size)
        assertEquals("好了", repo.byDate("2026-11-16")?.content)
        assertEquals(2, repo.all().size, "生成日 + 次日预制")
    }

    /** 闸只拦「外发素材的生成请求」：闸日之前的空日预制纯本地、零外发，照常落盘。 */
    @Test
    fun prefabDaysBeforeGateDayLandEvenWhenNeedsAck() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(anchorCard("2026-11-14"))
        val (backfill, engine) = backfill(
            repo, collectorWith(LocalDate.of(2026, 11, 16)),
            handler(mapOf()), acked = { false },
        )
        assertIs<DiaryBackfillOutcome.NeedsAck>(backfill.run())
        assertEquals(0, engine.requests.size)
        assertEquals(
            listOf("2026-11-14", "2026-11-15"), repo.all().map { it.date },
            "锚点在场；11-15 空日预制已落，11-16 闸住",
        )
        assertEquals("今日无事。", repo.byDate("2026-11-15")?.content)
    }

    @Test
    fun failedDayKeepsProgressAndResumesFromItNextOpen() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(anchorCard("2026-11-14"))
        val collector = collectorWith(
            LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 17),
        )
        // 11-16 第一次失败（网络断），重跑时成功
        var firstAttemptFailed = false
        val failingHandler: suspend (com.meapet.mobile.client.HttpRequest) -> HttpResponse = { request ->
            val body = (request.body as RequestBody.Json).content
            if (body.contains("日期：2026-11-16") && !firstAttemptFailed) {
                firstAttemptFailed = true
                throw ConnectException("第一次断网")
            }
            HttpResponse(200, fakeChatResponse(diaryJson("补上了")).encodeToByteArray(), "application/json")
        }
        val (backfill, engine) = backfill(repo, collector, failingHandler)

        val failed = assertIs<DiaryBackfillOutcome.Failed>(backfill.run())
        assertEquals("2026-11-16", failed.day.toString())
        assertIs<ConnectException>(failed.error)
        // 失败日之前的空日预制已落盘（Failed 不打断进度），失败日本身不落
        assertEquals(
            listOf("2026-11-14", "2026-11-15"), repo.all().map { it.date },
            "锚点 11-14 + 区间首日 11-15 的空日预制",
        )

        // 下次打开重跑：从断点日续补，已落盘的预制不重写
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(listOf("2026-11-16", "2026-11-17"), done.days.map { it.toString() })
        assertEquals(3, engine.requests.size, "累计：第一次断 1 次 + 重跑成功 2 次")
        assertEquals(4, repo.all().size, "锚点 1 + 预制 1 + 生成 2")
        assertEquals("补上了", repo.byDate("2026-11-16")?.content)
        assertEquals("补上了", repo.byDate("2026-11-17")?.content)
    }

    /**
     * 数据管理清除过的空库不是全新安装（真机实测 2026-12-05）：清除锚点之前不得回填。
     * 真机形状 = 素材从更早开始、清除日记后补记把更早那天重新生成回来（还发了 API 请求），
     * 管理行「清除后反复出现有 1 条」。钉死：起点收在清除日次日，清除前素材一天都不落。
     */
    @Test
    fun clearedLibraryDoesNotRefillBeforeClearAnchor() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        // 素材横跨清除日前后：11-01（清除前）与 11-16（清除后一天）
        val (backfill, engine) = backfill(
            repo,
            collectorWith(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 16)),
            handler(mapOf("2026-11-16" to diaryJson("清除后聊的"))),
        )
        // 模拟「清除发生在 11-15」（clearAll 落的就是当天；这里注入固定日期）
        repo.markClearedOn(LocalDate.of(2026, 11, 15))

        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(
            listOf("2026-11-16", "2026-11-17"), done.days.map { it.toString() },
            "起点必须收在清除日次日，不得从最早素材日回填",
        )
        assertEquals(1, engine.requests.size, "只有清除后那天发 API，已清除时段不得再花 API")
        assertEquals("清除后聊的", repo.byDate("2026-11-16")?.content)
        assertNull(repo.byDate("2026-11-01"), "已清除时段的最早素材不得复活")
        assertNull(repo.byDate("2026-11-15"), "清除当天的素材也不得成日记")
    }

    /** 没清除过（锚点缺席）：空库引导行为不变（从最早素材日全窗补齐）。 */
    @Test
    fun clearedAnchorAbsentKeepsFreshInstallGuidance() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        assertNull(repo.clearedOn(), "从未清除 = 无锚点")
        val (backfill, engine) = backfill(
            repo, collectorWith(LocalDate.of(2026, 11, 10)),
            handler(mapOf("2026-11-10" to diaryJson("没清除过的引导"))),
        )
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(8, done.days.size, "11-10..11-17 全窗：锚点缺席时引导照旧")
        assertEquals(1, engine.requests.size)
    }
}
