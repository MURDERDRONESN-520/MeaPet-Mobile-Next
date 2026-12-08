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

package com.meapet.mobile.opening.fallback

import com.meapet.mobile.opening.OpeningMaterial
import com.meapet.mobile.opening.OpeningSnippet
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 兜底响应选择器的五条反证实验（dynamic-opening-fallback）：
 * 末行兜底 / 洗牌轮转 / 节日最具体优先 / 同日锁定 / 冷却与 onceOnly。
 * linesOf 用假函数注入（不经 Android Resources），store 用内存实现。
 */
class ResponseSelectorTest {

    private val today = LocalDate.of(2026, 2, 17) // 春节
    private val facts = CalendarFacts(
        date = today,
        festivalId = "spring_festival",
        phase = Phase.DAY,
        weekday = DayOfWeek.TUESDAY,
        period = DayPeriod.MORNING,
        season = Season.WINTER,
    )
    private val emptyMaterial = OpeningMaterial(today, listOf(listOf(OpeningSnippet("日期时间", "2026-02-17"))))

    /** 假 linesOf：资源 id → 文本列表。 */
    private fun linesOf(map: Map<Int, List<String>>): (Int) -> List<String> = { map[it] ?: emptyList() }

    @Test
    fun noRuleMatchesFallsBackToGenericNonEmpty() {
        // 反证：规则全过滤为空仍有兜底
        val generic = 99
        val rules = listOf(
            ResponseRule(priority = 10, conditions = setOf(ResponseCondition.Festival("christmas", Phase.DAY)), group = ResponseGroup(1)),
            ResponseRule(priority = Int.MAX_VALUE, conditions = emptySet(), group = ResponseGroup(generic)),
        )
        val selector = ResponseSelector(rules, FallbackPickStore.InMemory(), linesOf(mapOf(generic to listOf("通用句"))))
        val text = selector.pick(facts.copy(festivalId = null, phase = null), today, emptyMaterial)
        assertEquals("通用句", text)
    }

    @Test
    fun fallbackNeverReturnsEmptyEvenWhenAllPoolsEmpty() {
        val selector = ResponseSelector(
            rules = listOf(ResponseRule(priority = Int.MAX_VALUE, conditions = emptySet(), group = ResponseGroup(1))),
            store = FallbackPickStore.InMemory(),
            linesOf = { emptyList() },
        )
        assertTrue(selector.pick(facts, today, emptyMaterial).isNotBlank())
    }

    @Test
    fun shuffleRotationNeverRepeatsLastLineAsNextFirst() {
        // 反证：下一组首 ≠ 上组尾（连抽 N 次，断言相邻两次不同）
        val pool = 1
        // cooldownDays=0：本测试只验轮转（排除冷却干扰）
        val rules = listOf(
            ResponseRule(
                priority = Int.MAX_VALUE, conditions = emptySet(), group = ResponseGroup(pool),
                lineMeta = listOf(
                    ResponseLineMeta(cooldownDays = 0), ResponseLineMeta(cooldownDays = 0),
                    ResponseLineMeta(cooldownDays = 0),
                ),
            )
        )
        var currentDay = today
        val selector = ResponseSelector(
            rules, FallbackPickStore.InMemory(), linesOf(mapOf(pool to listOf("A", "B", "C"))),
            random = Random(42), todayProvider = { currentDay },
        )
        // 同日锁定会固定同一句——这里改日期触发跨天，验证轮转
        var previous = ""
        for (day in 1..10) {
            val d = today.plusDays(day.toLong())
            currentDay = d
            val text = selector.pick(facts.copy(date = d), d, emptyMaterial)
            assertTrue("相邻两次不应相同（$previous → $text）", text != previous)
            previous = text
        }
    }

    @Test
    fun mostSpecificFestivalWins() {
        // 反证：除夕同时命中多个节日 → 选具体度最高的规则（priority 最小）
        val spring = 1
        val winter = 2
        val rules = listOf(
            ResponseRule(priority = 10, conditions = setOf(ResponseCondition.Festival("spring_festival", Phase.DAY)), group = ResponseGroup(spring)),
            ResponseRule(priority = 90, conditions = setOf(ResponseCondition.Festival("winter", Phase.DAY)), group = ResponseGroup(winter)),
        )
        val selector = ResponseSelector(
            rules, FallbackPickStore.InMemory(),
            linesOf(mapOf(spring to listOf("春节句"), winter to listOf("冬季句"))),
        )
        assertEquals("春节句", selector.pick(facts, today, emptyMaterial))
    }

    @Test
    fun sameDayReentryReturnsSameLine() {
        // 反证：同日重入锁定（防人设漂移）
        val pool = 1
        val rules = listOf(ResponseRule(priority = 90, conditions = emptySet(), group = ResponseGroup(pool)))
        val selector = ResponseSelector(
            rules, FallbackPickStore.InMemory(), linesOf(mapOf(pool to listOf("A", "B", "C"))),
            todayProvider = { today },
        )
        val first = selector.pick(facts, today, emptyMaterial)
        val second = selector.pick(facts, today, emptyMaterial)
        assertEquals("同日两次必须同一句", first, second)
    }

    @Test
    fun cooldownExcludesRecentlyUsedLines() {
        // 冷却中的行不进候选：用预置 store 让 0 号行在冷却中，断言只抽到 1 号行
        val pool = 1
        val rules = listOf(ResponseRule(priority = 90, conditions = emptySet(), group = ResponseGroup(pool)))
        val store = FallbackPickStore.InMemory().apply {
            save(PickState(cooldowns = mapOf(0 to today.plusDays(7).toString())))
        }
        val selector = ResponseSelector(rules, store, linesOf(mapOf(pool to listOf("A", "B"))), todayProvider = { today })
        assertEquals("B", selector.pick(facts, today, emptyMaterial))
    }

    @Test
    fun pickStateCodecRoundTrip() {
        val state = PickState(
            pickedDate = "2026-02-17", lastLineId = 2, lastRes = 42,
            onceUsed = setOf(1, 3), cooldowns = mapOf(0 to "2026-02-24", 5 to "2026-03-01"),
        )
        val decoded = PickStateCodec.decode(PickStateCodec.encode(state))
        assertEquals(state, decoded)
    }

    @Test
    fun lunarFestivalTableHasSpringFestivalOnCorrectDate() {
        assertEquals("spring_festival", LunarFestivalDates.festivalOn(LocalDate.of(2026, 2, 17)))
        assertEquals("mid_autumn", LunarFestivalDates.festivalOn(LocalDate.of(2026, 9, 25)))
        assertEquals(null, LunarFestivalDates.festivalOn(LocalDate.of(2026, 12, 3)))
    }

    @Test
    fun festivalCalendarGivesPhaseWindowAndMostSpecific() {
        val day = FestivalCalendar.festivalOn(LocalDate.of(2026, 2, 17))
        assertEquals("spring_festival" to Phase.DAY, day)
        val pre = FestivalCalendar.festivalOn(LocalDate.of(2026, 2, 15)) // 节前 2 天
        assertEquals("spring_festival" to Phase.PRE, pre)
        val post = FestivalCalendar.festivalOn(LocalDate.of(2026, 2, 19)) // 节后 2 天
        assertEquals("spring_festival" to Phase.POST, post)
    }

    @Test
    fun floatingFestivalMotherDayIsSecondSundayOfMay() {
        // 2026-05-10 = 五月第二个周日
        assertEquals("mother_day" to Phase.DAY, FestivalCalendar.festivalOn(LocalDate.of(2026, 5, 10)))
    }
}
