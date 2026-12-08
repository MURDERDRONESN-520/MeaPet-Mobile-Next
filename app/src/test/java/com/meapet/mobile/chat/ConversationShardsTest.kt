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

import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 分片的命名与切分判据（纯函数部分）。
 *
 * 这里钉的是两件将来会被"分片管理器"依赖的事：
 * **片名即索引**（列目录 + 一个正则就是全部片）与**归档线不许越过压缩边界**。
 */
class ConversationShardsTest {

    private val zone = ZoneOffset.UTC
    private val nov = YearMonth.of(2026, 11)

    /** epoch 毫秒，落在指定年月的某一天。 */
    private fun at(month: YearMonth, day: Int): Long =
        month.atDay(day).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun msg(id: String, month: YearMonth, day: Int = 1) =
        ChatMessage(role = ChatRole.user, content = "c$id", id = id, timestamp = at(month, day))

    @Test
    fun shardNamesRoundTripAndRejectNeighbours() {
        assertEquals("meapet_conversation_2026-11.json", ConversationShards.shardName(nov))
        assertEquals(nov, ConversationShards.monthOf("meapet_conversation_2026-11.json"))
        // 活动片不是归档片
        assertNull(ConversationShards.monthOf(ConversationShards.ACTIVE_NAME))
        // 升级留档与损坏文件不是归档片
        assertNull(ConversationShards.monthOf("meapet_conversation.json.v1.bak"))
        assertNull(ConversationShards.monthOf("meapet_conversation.json.corrupt"))
        // 旧的 /compact 副本名长得像，但不是片——它已经随分层改造删掉了，别让它混进索引
        assertNull(ConversationShards.monthOf("meapet_conversation_compact_20261105T120000Z.json"))
        assertNull(ConversationShards.monthOf("meapet_conversation_2026-13.json"))
    }

    @Test
    fun periodLineArchivesEverythingOlder() {
        val oct = YearMonth.of(2026, 10)
        val msgs = listOf(msg("a", oct), msg("b", oct), msg("c", nov), msg("d", nov))
        // 没有压缩边界 ⇒ 上界是列表长度，归档只受周期线约束
        assertEquals(2, ConversationShards.archiveCut(msgs, nov, boundaryIndex = msgs.size, zone = zone, contextStartIndex = 99))
        assertEquals(
            listOf("a", "b"),
            ConversationShards.groupByMonth(msgs.take(2), zone).values.flatten().map { it.id }
        )
    }

    /** 归档线越过压缩边界，就会把摘要的上下文一起归档掉——模型丢前情去续话。 */
    @Test
    fun archiveNeverCrossesTheBoundary() {
        val oct = YearMonth.of(2026, 10)
        val msgs = (1..6).map { msg("m$it", oct) } + listOf(msg("n1", nov), msg("n2", nov))
        assertEquals(3, ConversationShards.archiveCut(msgs, nov, boundaryIndex = 3, zone = zone, contextStartIndex = 99))
        assertEquals(0, ConversationShards.archiveCut(msgs, nov, boundaryIndex = 0, zone = zone, contextStartIndex = 99))
        // 边界比周期线更靠后时，周期线说话
        assertEquals(6, ConversationShards.archiveCut(msgs, nov, boundaryIndex = 8, zone = zone, contextStartIndex = 99))
    }

    /**
     * 归档线不许越过上下文游标：切走"还在发"的消息，用户会突然觉得它不记得上周的事了，
     * 而盘上明明还在。这条上界是后加的——只按周期线与边界切时，跨月又没压缩过的会话会中招。
     */
    @Test
    fun archiveNeverCrossesTheContextCursor() {
        val oct = YearMonth.of(2026, 10)
        val msgs = (1..6).map { msg("m$it", oct, it + 1) } + listOf(msg("n1", nov, 5), msg("n2", nov, 9))
        // 周期线在 6、没有边界，但游标在 3 ⇒ 只切 3 条，第 4 条起仍在上下文里
        assertEquals(3, ConversationShards.archiveCut(msgs, nov, boundaryIndex = msgs.size, contextStartIndex = 3, zone = zone))
        // 游标比周期线更靠后时，周期线说话
        assertEquals(6, ConversationShards.archiveCut(msgs, nov, boundaryIndex = msgs.size, contextStartIndex = 8, zone = zone))
    }

    @Test
    fun wholeActiveMonthOrNone() {
        val oct = YearMonth.of(2026, 10)
        val allNow = listOf(msg("a", nov), msg("b", nov))
        assertEquals(0, ConversationShards.archiveCut(allNow, nov, boundaryIndex = 2, zone = zone, contextStartIndex = 99))
        val allOld = listOf(msg("a", oct))
        assertEquals(1, ConversationShards.archiveCut(allOld, nov, boundaryIndex = 1, zone = zone, contextStartIndex = 99))
        assertEquals(0, ConversationShards.archiveCut(emptyList(), nov, boundaryIndex = 0, contextStartIndex = 0, zone = zone))
    }

    @Test
    fun groupsComeBackInMonthOrder() {
        val oct = YearMonth.of(2026, 10)
        val sep = YearMonth.of(2026, 9)
        val grouped = ConversationShards.groupByMonth(
            listOf(msg("a", nov), msg("b", sep), msg("c", oct)),
            zone
        )
        assertEquals(listOf(sep, oct, nov), grouped.keys.toList(), "归档顺序按月份从前到后")
    }
}
