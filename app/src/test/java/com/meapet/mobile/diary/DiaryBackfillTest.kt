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
        return DiaryMaterialCollector(manager, memoryRepository = null, zone = zone)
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

    @Test
    fun emptyLibraryBootstrapsOnlyLastSevenDaysWithoutApi() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        val (backfill, engine) = backfill(repo, collectorWith(), handler(mapOf()))
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(7, done.days.size, "空库引导：只补最近 7 天（实现默认，待人裁）")
        assertEquals(0, engine.requests.size, "全空素材不花一次 API")
        assertEquals("今日无事。", repo.byDate(yesterday.toString())?.content)
        assertEquals(today.minusDays(7).toString(), repo.all().minOf { it.date })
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

        assertIs<DiaryBackfillOutcome.NeedsAck>(backfill.run())
        assertEquals(0, engine.requests.size, "闸在生成器：整个区间一个请求都没发")
        // 闸只拦「外发素材的生成请求」：空日预制纯本地、零外发，照常落盘（11-11..11-15 五天）
        assertEquals(5, repo.all().size)
        assertEquals("2026-11-15", repo.all().maxOf { it.date })

        acked = true
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(listOf("2026-11-16", "2026-11-17"), done.days.map { it.toString() })
        assertEquals(1, engine.requests.size)
        assertEquals("好了", repo.byDate("2026-11-16")?.content)
    }

    @Test
    fun failedDayKeepsProgressAndResumesFromItNextOpen() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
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
        val (backfill, _) = backfill(repo, collector, failingHandler)

        val failed = assertIs<DiaryBackfillOutcome.Failed>(backfill.run())
        assertEquals("2026-11-16", failed.day.toString())
        assertIs<ConnectException>(failed.error)
        // 失败日之前的空日预制已落盘（Failed 不打断进度），失败日本身不落
        assertEquals(5, repo.all().size, "空库引导起点 11-11，11-11..11-15 五天空日预制")
        assertEquals("2026-11-15", repo.all().maxOf { it.date }, "进度锚在断点前最后一天")

        // 下次打开重跑：从断点日续补，已落盘的预制不重写
        val done = assertIs<DiaryBackfillOutcome.Done>(backfill.run())
        assertEquals(listOf("2026-11-16", "2026-11-17"), done.days.map { it.toString() })
        assertEquals(7, repo.all().size)
        assertEquals("补上了", repo.byDate("2026-11-17")?.content)
    }
}
