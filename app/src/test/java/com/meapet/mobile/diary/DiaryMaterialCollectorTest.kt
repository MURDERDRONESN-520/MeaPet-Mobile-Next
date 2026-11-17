package com.meapet.mobile.diary

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationEnvelope
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.chat.JsonConversationStore
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryRepository
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 素材采集的两路钉子：聊天路（活动历史 + 归档片）按日过滤与三类排除、
 * 记忆路按「当天形成」取。日窗用 UTC 钉死，跨天的消息不许串日。
 */
class DiaryMaterialCollectorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val zone = ZoneId.of("UTC")
    private val day = LocalDate.of(2026, 11, 16)

    private fun at(date: LocalDate, hour: Int, minute: Int = 0): Long =
        date.atTime(hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun collector(cm: ConversationManager?, repo: MemoryRepository?) =
        DiaryMaterialCollector(cm, repo, zone = zone)

    /** 系统消息/发送失败/压缩摘要不进素材；注入的识屏消息进；跨日不串。 */
    @Test
    fun chatRouteFiltersExcludesAndKeepsInjected() = runTest {
        val mgr = ConversationManager()
        mgr.addMessage(ChatMessage(ChatRole.user, "早上的话", timestamp = at(day, 9)))
        mgr.addMessage(ChatMessage(ChatRole.system, "系统提示不算素材", timestamp = at(day, 9, 1)))
        mgr.addMessage(ChatMessage(ChatRole.user, "没送达的不算", timestamp = at(day, 10), failed = true))
        mgr.addMessage(ChatMessage(ChatRole.assistant, "压缩摘要不算", timestamp = at(day, 11), summary = true))
        mgr.addMessage(ChatMessage(ChatRole.assistant, "下午的回复", timestamp = at(day, 15)))
        mgr.addMessage(ChatMessage(ChatRole.user, "屏上内容要含", timestamp = at(day, 16), injected = true))
        mgr.addMessage(ChatMessage(ChatRole.user, "昨天的不算", timestamp = at(day.minusDays(1), 20)))
        mgr.addMessage(ChatMessage(ChatRole.user, "明天的不算", timestamp = at(day.plusDays(1), 8)))

        val mat = collector(mgr, null).collect(day)

        assertEquals(listOf("早上的话", "下午的回复", "屏上内容要含"), mat.chat.map { it.content })
        assertTrue("识屏注入消息是素材（裁定：需要含）", mat.chat.last().injected)
        assertFalse("注入消息是应用替用户塞的，不算主人亲口", mat.chat.last().fromUser)
        assertFalse(mat.isEmpty)
    }

    /** 归档片里的历史照样是素材——清屏/归档不走样（裁定：清屏不清历史）。 */
    @Test
    fun chatRouteReachesArchivedShards() = runTest {
        val nov = YearMonth.of(2026, 11)
        val oct = YearMonth.of(2026, 10)
        val dir = tmp.newFolder()
        val store = JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined), nowMonth = { nov })
        store.persist(
            ConversationEnvelope(
                contextStart = 1,
                messages = listOf(
                    ChatMessage(ChatRole.user, "十月里说的事", id = "o1", timestamp = at(LocalDate.of(2026, 10, 3), 14)),
                    ChatMessage(ChatRole.assistant, "十一月里答的话", id = "n1", timestamp = at(LocalDate.of(2026, 11, 5), 10)),
                ),
            )
        )
        store.loadEnvelope() // 触发机会主义归档：o1 滚进十月片

        val mgr = ConversationManager(store = store)
        mgr.restore(store.loadEnvelope())

        val octDay = collector(mgr, null).collect(LocalDate.of(2026, 10, 3))
        assertEquals(listOf("十月里说的事"), octDay.chat.map { it.content })

        val novDay = collector(mgr, null).collect(LocalDate.of(2026, 11, 5))
        assertEquals(listOf("十一月里答的话"), novDay.chat.map { it.content })
    }

    /** 记忆路取「当天形成」的条目，按时间序；别天形成今天才想起的不算。 */
    @Test
    fun memoryRouteTakesItemsFormedThatDay() = runTest {
        val repo = MemoryRepository(tmp.newFolder())
        repo.save(MemoryItem(id = "m1", content = "前一天形成的", createdAt = at(day.minusDays(1), 12)))
        repo.save(MemoryItem(id = "m2", content = "当天中午形成", createdAt = at(day, 12)))
        repo.save(MemoryItem(id = "m3", content = "当天傍晚形成", createdAt = at(day, 18)))

        val mat = collector(null, repo).collect(day)

        assertEquals(listOf("当天中午形成", "当天傍晚形成"), mat.memories)
        assertTrue(mat.chat.isEmpty())
        assertFalse(mat.isEmpty)
    }

    /** 两路都空 ⇒ 无事日，上层据此走「今日无事」预制，不发起生成。 */
    @Test
    fun emptyDayIsRecognizedAsEmpty() = runTest {
        val mat = collector(ConversationManager(), MemoryRepository(tmp.newFolder())).collect(day)
        assertTrue(mat.isEmpty)
        assertTrue(mat.chat.isEmpty())
        assertTrue(mat.memories.isEmpty())
    }

    /**
     * 最早有素材日：两源取最早；system/失败/摘要不把锚点拉早（它们不是那天发生过的事）；
     * 全空 = null。空库补写的「只此一次的初始化」从它定起点。
     */
    @Test
    fun firstMaterialDayTakesEarliestAcrossSourcesIgnoringNonMaterial() = runTest {
        val mgr = ConversationManager()
        mgr.addMessage(ChatMessage(ChatRole.user, "真正的最早", timestamp = at(LocalDate.of(2026, 11, 3), 10)))
        mgr.addMessage(ChatMessage(ChatRole.system, "系统消息不算素材", timestamp = at(LocalDate.of(2026, 11, 1), 8)))
        mgr.addMessage(ChatMessage(ChatRole.user, "发送失败不算", timestamp = at(LocalDate.of(2026, 11, 2), 8), failed = true))
        val repo = MemoryRepository(tmp.newFolder())
        repo.save(MemoryItem(id = "m1", content = "记忆比聊天更早", createdAt = at(LocalDate.of(2026, 11, 2), 12)))

        assertEquals(LocalDate.of(2026, 11, 2), collector(mgr, repo).firstMaterialDay())
        assertEquals(LocalDate.of(2026, 11, 3), collector(mgr, null).firstMaterialDay())
        assertNull(collector(ConversationManager(), MemoryRepository(tmp.newFolder())).firstMaterialDay())
    }
}
