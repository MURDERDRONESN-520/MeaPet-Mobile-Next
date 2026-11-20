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
        return DiaryBackfill(collector, generator, repo, today = { today }) to engine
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

    /** 首开强等待（人裁 2026-11-21）的进度源：先报总窗，再逐天报完成数。 */
    @Test
    fun progressReportsWindowThenPerDayCompletion() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(anchorCard("2026-11-14"))
        val (backfill, engine) = backfill(
            repo, collectorWith(LocalDate.of(2026, 11, 16)),
            handler(mapOf("2026-11-16" to diaryJson("那天主人带我去了海边"))),
        )
        val progress = mutableListOf<Pair<Int, Int>>()
        assertIs<DiaryBackfillOutcome.Done>(
            backfill.run(onProgress = { done, total -> progress.add(done to total) }),
        )
        assertEquals(
            listOf(0 to 3, 1 to 3, 2 to 3, 3 to 3),
            progress,
            "总窗 3 天：起点 (0,3) + 逐天完成 (1..3,3)",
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
}
