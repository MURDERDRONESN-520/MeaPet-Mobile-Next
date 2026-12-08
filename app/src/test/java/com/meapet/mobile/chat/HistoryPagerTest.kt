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

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 翻阅粒度：轮次对齐分页（人 2026-11-16 裁，取代"一翻一整月"）。
 *
 * 这里钉的优先级是：**切点落在提问起点** 高于 **页大小**。页大小不对只是翻得难受，
 * 切点不对就是翻出来的第一句没头没尾——而分片按自然月切，跨月的那一轮天然会被切开，
 * 所以"最老一段带不带半轮"这条也得钉住，否则那几条谁都翻不到。
 */
class HistoryPagerTest {

    private fun user(i: Int) = ChatMessage(role = ChatRole.user, content = "u$i", id = "u$i")
    private fun asst(i: Int) = ChatMessage(role = ChatRole.assistant, content = "a$i", id = "a$i")
    private fun sys(i: Int) = ChatMessage(role = ChatRole.system, content = "s$i", id = "s$i")

    /** n 轮问答 = 2n 条，由旧到新。 */
    private fun turns(n: Int): List<ChatMessage> = (0 until n).flatMap { listOf(user(it), asst(it)) }

    private fun ids(pool: List<ChatMessage>, take: Int) = pool.takeLast(take).map { it.id }

    /** 一轮：一条提问 + [answers] 条回答（回答可以很多，用来逼出上限/下限的冲突）。 */
    private fun turn(answers: Int) = listOf(user(0)) + (0 until answers).map { asst(it) }

    @Test
    fun emptyPoolTakesNothing() = assertEquals(0, HistoryPager.pageSize(emptyList()))

    /** 整池不够下限时一次翻光——宁可一页少，也不能让剩下的永远翻不到。 */
    @Test
    fun smallPoolIsTakenWhole() {
        val pool = turns(3)
        assertEquals(6, HistoryPager.pageSize(pool))
    }

    /** 一轮 60 条（长回答）单轮就超了下限：仍按整轮取，切点不夹在轮中间。 */
    @Test
    fun longSingleTurnStillTakenWhole() {
        val pool = listOf(user(0)) + (0 until 80).map { asst(it) } + turns(1).map { it }
        val take = HistoryPager.pageSize(pool)
        assertEquals(pool.size, take)
    }

    /** MIN_PAGE=50、MIN_TURNS=2：80 条 40 轮的池子，取走的是"满足下限的最小窗口"= 50 条。 */
    @Test
    fun pageIsTheSmallestWindowMeetingBothMinimums() {
        val pool = turns(40)
        val take = HistoryPager.pageSize(pool)
        assertEquals(HistoryPager.MIN_PAGE, take)
        assertEquals(ChatRole.user, pool[pool.size - take].role, "切点没落在提问起点，翻出来第一句是半截回答")
    }

    /** 每轮只有 1 条（用户连发、宠物没回）→ 要凑够 50 条就得吃满 50 个起点，不该超。 */
    @Test
    fun singleMessageTurnsFillByCount() {
        val pool = (0 until 200).map { user(it) }
        val take = HistoryPager.pageSize(pool)
        assertEquals(HistoryPager.MIN_PAGE, take)
    }

    /** 回答很长时页由"轮数"决定：两条 24 条的回答，2 轮就够 50 条。 */
    @Test
    fun longAnswersFillPageByTurnCount() {
        val pool = (0 until 20).flatMap { listOf(user(it)) + (0 until 24).map { a -> asst(a) } }
        val take = HistoryPager.pageSize(pool)
        val starts = pool.takeLast(take).count { it.role == ChatRole.user }
        assertEquals(HistoryPager.MIN_TURNS, starts)
        assertTrue(take >= HistoryPager.MIN_PAGE)
    }

    /**
     * 上限与条数下限冲突时**上限赢**：这里取 48 条（差 2 条没到 MIN_PAGE）比交出一个
     * 528 条的整页划算——条数下限防的是「一页只有两句话，得连点十几下」，48 条没这症状。
     */
    @Test
    fun capBeatsCountFloorButNeverTurnFloor() {
        val pool = turn(479) + turn(45) + turn(1)   // 480 + 46 + 2 = 528 条，3 轮
        val take = HistoryPager.pageSize(pool)
        assertEquals(48, take)
        assertTrue(take <= HistoryPager.MAX_PAGE, "这一页应该收进上限")
        assertEquals(HistoryPager.MIN_TURNS, pool.takeLast(take).count { it.role == ChatRole.user })
        assertEquals(ChatRole.user, pool[pool.size - take].role, "收小之后切点仍须在提问起点")
    }

    /** 上限与「至少两轮」冲突时**轮数下限赢**：宁可整页 602 条超上限，也不只给一轮孤答。 */
    @Test
    fun turnFloorBeatsCap() {
        val pool = turn(300) + turn(300)
        val take = HistoryPager.pageSize(pool)
        assertEquals(pool.size, take)
        assertTrue(take > HistoryPager.MAX_PAGE, "这里必须超上限，否则只能拆轮或只给一轮")
    }

    /** 单轮本身超过上限：整轮取走。成对不拆比上限要紧，夹在轮中间才是这里唯一的坏结果。 */
    @Test
    fun singleTurnOverCapIsTakenRatherThanSplit() {
        val giant = listOf(user(0)) + (0 until 600).map { asst(it) }
        val pool = giant + turns(1)
        val take = HistoryPager.pageSize(pool)
        assertTrue(take > HistoryPager.MAX_PAGE, "宁可超上限也不拆轮：$take")
        assertEquals(pool.size, take)
    }

    /**
     * 池子最老一段是跨月切片留下的半轮（提问在更早的片里）。
     * 只要没翻到底就把它留在池子里（翻出来也是没头的一句）；
     * 真正翻到底时把它一并带走——否则那几条永远见不到。
     */
    @Test
    fun leadingOrphanSurvivesUntilTheLastPage() {
        val pool = listOf(asst(999)) + turns(60)  // 121 条，最老是半轮
        val first = HistoryPager.takePage(pool)
        assertTrue(first.remaining.isNotEmpty())
        assertTrue(first.page.none { it.id == "a999" }, "还没翻到底就把半轮翻出来")

        var remaining = first.remaining
        var guard = 0
        var lastPage = first.page
        while (remaining.isNotEmpty()) {
            val next = HistoryPager.takePage(remaining)
            assertTrue(next.page.isNotEmpty(), "翻页没有前进，会死循环：剩 ${remaining.size} 条")
            remaining = next.remaining
            lastPage = next.page
            assertTrue(++guard < 20)
        }
        assertTrue(lastPage.any { it.id == "a999" }, "翻到底也没带走最老那段半轮")
    }

    /** 摘要行是 system：它跟着后面那一轮走，自己不算起点。 */
    @Test
    fun summaryLinesAreNotTurnStarts() {
        val pool = turns(30) + listOf(sys(0), user(100), asst(100))
        val take = HistoryPager.pageSize(pool)
        assertEquals(ChatRole.user, pool[pool.size - take].role)
    }

    /** 整池没有提问起点：一次取光，怎么切都拆不散东西。 */
    @Test
    fun poolWithoutAnyTurnStartIsTakenWhole() {
        val pool = (0 until 300).map { asst(it) }
        assertEquals(300, HistoryPager.pageSize(pool))
    }

    @Test
    fun takePageSplitsPoolIntoPageAndRemainder() {
        val pool = turns(40)
        val taken = HistoryPager.takePage(pool)
        assertEquals(ids(pool, taken.page.size), taken.page.map { it.id })
        assertEquals(pool.size - taken.page.size, taken.remaining.size)
        assertTrue(taken.page.last().id == pool.last().id, "页必须贴着最新一端")
    }
}
