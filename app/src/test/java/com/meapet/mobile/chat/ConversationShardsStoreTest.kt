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
import kotlin.test.assertFalse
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

    private fun storeIn(dir: File) = JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined), nowMonth = { nov })

    @Test
    fun olderMonthsRollIntoShardsOnLoad() = runTest {
        val dir = tmp.newFolder()
        val seed = listOf(msg("a", oct, 3), msg("b", oct, 9), msg("c", nov, 2), msg("d", nov, 5))
        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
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
        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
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
        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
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
        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 1, messages = listOf(msg("a", oct, 3), msg("c", nov, 12))))
        storeIn(dir).loadEnvelope()

        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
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
        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 1, messages = listOf(msg("a", oct, 3), msg("c", nov, 12))))
        repeat(3) { storeIn(dir).loadEnvelope() }

        val octShard = assertNotNull(storeIn(dir).loadArchived(oct))
        assertEquals(listOf("a"), octShard.messages.map { it.id })
        assertEquals(listOf("c"), storeIn(dir).loadEnvelope().messages.map { it.id })
    }
    /**
     * 归档行支持修改与多选删除（人裁），所以删除必须能同时落到活动段与归档片。
     * 这条同时钉住那个顺序坑：活动段先删完再判归属，就会把"刚被删的"误认成"在片里的"，
     * 结果是活动段漏删、归档段被当成活动段处理。
     */
    @Test
    fun deleteReachesBothActiveAndShard() = runTest {
        val dir = tmp.newFolder()
        val seed = listOf(msg("o1", oct, 4), msg("o2", oct, 9), msg("n1", nov, 5), msg("n2", nov, 11))
        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 2, messages = seed))
        val manager = ConversationManager(contextTokenBudget = { Int.MAX_VALUE }, store = storeIn(dir))
        manager.restore(storeIn(dir).loadEnvelope())

        assertEquals(listOf("n1", "n2"), manager.getMessages().map { it.id }, "启动滚动已把十月那段归档")
        assertEquals(1, manager.archivedMonths().size)

        val removed = manager.removeEverywhere(setOf("o1", "n1"))

        assertEquals(2, removed, "一段在片里、一段在活动，两边都要数进来")
        assertEquals(listOf("n2"), manager.getMessages().map { it.id })
        val shard = assertNotNull(storeIn(dir).loadArchived(oct))
        assertEquals(listOf("o2"), shard.messages.map { it.id })
    }

    /** 片被删空就该从索引里消失——留着空片等于凭空多出一个"那个月存在过"的假象。 */
    @Test
    fun emptiedShardLeavesTheIndex() = runTest {
        val dir = tmp.newFolder()
        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 1, messages = listOf(msg("o1", oct, 4), msg("n1", nov, 5))))
        val manager = ConversationManager(contextTokenBudget = { Int.MAX_VALUE }, store = storeIn(dir))
        manager.restore(storeIn(dir).loadEnvelope())

        assertEquals(1, manager.removeEverywhere(setOf("o1")), "只删得掉片里那条")
        assertEquals(emptyList<java.time.YearMonth>(), manager.archivedMonths(), "空片要删掉文件")
    }

    /** 改归档段的一条：改到片里，且"未送达"标记一并清掉——改完就是改后的那句。 */
    @Test
    fun editReachesTheShardAndClearsFailed() = runTest {
        val dir = tmp.newFolder()
        val failedOld = ChatMessage(role = ChatRole.user, content = "十月没说出去的那句", id = "o1",
            timestamp = at(oct, 4), failed = true)
        JsonConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
            .persist(ConversationEnvelope(contextStart = 1, messages = listOf(failedOld, msg("n1", nov, 5))))
        val manager = ConversationManager(contextTokenBudget = { Int.MAX_VALUE }, store = storeIn(dir))
        manager.restore(storeIn(dir).loadEnvelope())

        assertTrue(manager.replaceContentEverywhere("o1", "改后的那句"))

        val shard = assertNotNull(storeIn(dir).loadArchived(oct))
        assertEquals("改后的那句", shard.messages.single().content)
        assertFalse(shard.messages.single().failed, "改完不该还挂着未送达")
    }

}
