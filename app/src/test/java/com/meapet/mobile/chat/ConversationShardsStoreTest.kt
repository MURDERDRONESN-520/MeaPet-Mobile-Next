package com.meapet.mobile.chat

import java.io.File
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 分片在**存储层**的行为：启动滚动、单片可读、游标平移、边界不越。
 *
 * `nowMonth` 是注入进来的——跨月这件事不能靠等一个月来测。
 */
class ConversationShardsStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val nov = YearMonth.of(2026, 11)
    private val oct = YearMonth.of(2026, 10)

    private fun at(month: YearMonth, day: Int) = month.atDay(day).atStartOfDay(ZoneOffset.UTC).toEpochSecond() * 1000

    private fun msg(id: String, month: YearMonth, day: Int = 1) = ChatMessage(
        role = ChatRole.user, content = "内容 $id", id = id, timestamp = at(month, day)
    )

    private fun storeIn(dir: File) = ConversationStore(dir, CoroutineScope(Dispatchers.Unconfined), nowMonth = { nov })

    @Test
    fun olderMonthsRollIntoShardsOnLoad() = runTest {
        val dir = tmp.newFolder()
        val seed = listOf(msg("a", oct, 3), msg("b", oct, 9), msg("c", nov, 2), msg("d", nov, 5))
        ConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 2, messages = seed))

        val active = storeIn(dir).loadEnvelope()

        assertEquals(listOf("c", "d"), active.messages.map { it.id }, "本月之外的要挪走")
        assertEquals(0, active.contextStart, "游标按切走的条数平移（2-2）")
        assertTrue(File(dir, "meapet_conversation_2026-10.json").isFile, "片名即索引：按月命名")

        val shard = storeIn(dir).loadArchived(oct)
        assertEquals(listOf("a", "b"), shard?.messages?.map { it.id })
        assertNull(storeIn(dir).loadArchived(YearMonth.of(2026, 7)), "没有那个月就没有那一片")
    }

    /** 摘要与它之后的原文都留在活动片：越过边界归档等于把前情锚点扔进档案柜。 */
    @Test
    fun boundaryKeepsItsContextInActiveShard() = runTest {
        val dir = tmp.newFolder()
        val seed = (1..6).map { msg("m$it", oct, it + 1) } + listOf(msg("n1", nov, 5), msg("n2", nov, 9))
        // 摘要就是 m2（下标 1）：它和它之后的原文都不许被切走
        ConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 2, compactSummaryId = "m2", messages = seed))

        val active = storeIn(dir).loadEnvelope()

        assertEquals(listOf("m2", "m3", "m4", "m5", "m6", "n1", "n2"), active.messages.map { it.id })
        assertEquals("m2", active.compactSummaryId, "边界存 id，切了片也不会指错")
        assertEquals(listOf("m1"), assertNotNull(storeIn(dir).loadArchived(oct)).messages.map { it.id })
    }

    /** 归档也不许越过上下文游标——切走"还在发"的那段，用户只会觉得它失忆了。 */
    @Test
    fun cursorKeepsInContextMessagesActive() = runTest {
        val dir = tmp.newFolder()
        val seed = (1..6).map { msg("m$it", oct, it + 1) } + listOf(msg("n1", nov, 5))
        ConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 4, messages = seed))

        val active = storeIn(dir).loadEnvelope()

        assertEquals(listOf("m5", "m6", "n1"), active.messages.map { it.id }, "游标以内的三条要留在活动片")
        assertEquals(0, active.contextStart, "游标按切走的条数平移后归零")
        assertEquals(listOf("m1", "m2", "m3", "m4"), assertNotNull(storeIn(dir).loadArchived(oct)).messages.map { it.id })
    }

    /**
     * 第二次滚动要往同一片里**追加**，而不是把已有的覆盖掉。
     * 日期都取月中：时间戳按 UTC 造，而 `archiveCut` 按系统时区判月，
     * 月初/月末落在哪一侧取决于跑测试的机器，别拿边界日子当测试数据。
     */
    @Test
    fun secondRollAppendsToTheSameShard() = runTest {
        val dir = tmp.newFolder()
        ConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 1, messages = listOf(msg("a", oct, 3), msg("c", nov, 12))))
        storeIn(dir).loadEnvelope()

        ConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 1, messages = listOf(msg("a2", oct, 21), msg("z", nov, 26))))
        val active = storeIn(dir).loadEnvelope()

        assertEquals(listOf("z"), active.messages.map { it.id })
        val octShard = assertNotNull(storeIn(dir).loadArchived(oct))
        assertEquals(listOf("a", "a2"), octShard.messages.map { it.id }, "同一片要追加，不能后一次覆盖前一次")
    }

    /** 重复滚动不许往同一片里塞重复条目（导入回滚、重试都会再走一遍这条路）。 */
    @Test
    fun repeatedRollDoesNotDuplicateShardEntries() = runTest {
        val dir = tmp.newFolder()
        ConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 1, messages = listOf(msg("a", oct, 3), msg("c", nov, 12))))
        repeat(3) { storeIn(dir).loadEnvelope() }

        val octShard = assertNotNull(storeIn(dir).loadArchived(oct))
        assertEquals(listOf("a"), octShard.messages.map { it.id })
        assertEquals(listOf("c"), storeIn(dir).loadEnvelope().messages.map { it.id })
    }
}
