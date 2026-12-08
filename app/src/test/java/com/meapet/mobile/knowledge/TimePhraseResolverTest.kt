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

package com.meapet.mobile.knowledge

import java.time.LocalDate
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 时间短语解析器的判据表。
 *
 * 基准日固定 **2026-11-18（周三）**，所有期望按它推：
 * 本周一=11-16，上一个完整周=11-09~11-15。
 *
 * 这些用例钉的不是"能不能解析"，而是**优先级**——
 * 「上周三」被「上周」吞掉、「前天」被「天」吞掉这类错法，只有整表跑一遍才看得见。
 */
class TimePhraseResolverTest {

    private val today = LocalDate.of(2026, 11, 18)

    private fun iso(s: String) = LocalDate.parse(s)

    private fun assertWindow(phrase: String, from: String, to: String) {
        val w = TimePhraseResolver.resolve(phrase, today)
            ?: throw AssertionError("解析失败：$phrase")
        assertEquals(iso(from), w.from, "$phrase 起点")
        assertEquals(iso(to), w.to, "$phrase 终点")
    }

    @Test
    fun relativeDays() {
        assertWindow("今天", "2026-11-18", "2026-11-18")
        assertWindow("昨天", "2026-11-17", "2026-11-17")
        assertWindow("前天", "2026-11-16", "2026-11-16")
        assertWindow("大前天", "2026-11-15", "2026-11-15")
    }

    /** 时段词只进 label，不许改日期。 */
    @Test
    fun timeOfDayWordsDoNotShiftDate() {
        assertWindow("前天晚上", "2026-11-16", "2026-11-16")
        assertWindow("昨天早上我们去了医院", "2026-11-17", "2026-11-17")
    }

    @Test
    fun daysAgoAndRecentSpans() {
        assertWindow("3天前", "2026-11-15", "2026-11-15")
        assertWindow("三天前", "2026-11-15", "2026-11-15")
        // 最近 N 天含今天 ⇒ 从 N-1 天前起算
        assertWindow("最近3天", "2026-11-16", "2026-11-18")
        assertWindow("过去一周", "2026-11-12", "2026-11-18")
        assertWindow("这几天", "2026-11-16", "2026-11-18")
    }

    @Test
    fun weeks() {
        assertWindow("本周", "2026-11-16", "2026-11-18")
        assertWindow("上周", "2026-11-09", "2026-11-15")
        assertWindow("上星期三", "2026-11-11", "2026-11-11")
        assertWindow("上周日", "2026-11-15", "2026-11-15")
        assertWindow("这周三", "2026-11-18", "2026-11-18")
    }

    /** 本周里还没到的日子＝未来，日记无未来 ⇒ 不猜。 */
    @Test
    fun futureWeekdayIsNull() {
        assertNull(TimePhraseResolver.resolve("本周五", today))
        assertNull(TimePhraseResolver.resolve("明天", today))
        assertNull(TimePhraseResolver.resolve("下周三", today))
    }

    @Test
    fun monthsAndAbsoluteDates() {
        assertWindow("本月", "2026-11-01", "2026-11-18")
        assertWindow("上个月", "2026-10-01", "2026-10-31")
        assertWindow("3月5日", "2026-03-05", "2026-03-05")
        // 12月25日在 11 月里还没到 ⇒ 回看去年
        assertWindow("12月25号", "2025-12-25", "2025-12-25")
    }

    /** 整句里捞短语（默认档不预先让模型抽短语时走这条）。 */
    @Test
    fun findsPhraseInsideQuestion() {
        val w = TimePhraseResolver.findWindow("你还记得上周三我们一起做了什么吗", today)
            ?: throw AssertionError("整句解析失败")
        assertEquals(iso("2026-11-11"), w.from)
        assertEquals("上周三", w.label)
    }

    /** 整年窗口。「去年今天」这类复合说法刻意不支持：退化成整年（宽而不歪）好过猜某一天。 */
    @Test
    fun yearSpans() {
        assertWindow("去年", "2025-01-01", "2025-12-31")
        assertWindow("今年", "2026-01-01", "2026-11-18")
        assertWindow("前年", "2024-01-01", "2024-12-31")
        assertWindow("去年今天", "2025-01-01", "2025-12-31")
    }

    @Test
    fun noTimePhraseIsNull() {
        assertNull(TimePhraseResolver.findWindow("我们聊过什么", today))
        assertNull(TimePhraseResolver.findWindow("天气怎么样", today))
    }

    /**
     * 星期字只认紧跟前缀那一个，且后面接成复合词时不认。
     * 读不出"某一天"时的后果必须是**退化成整周窗口**（宽而不歪），
     * 而不是自信地指到错误的那一天。
     */
    @Test
    fun weekdayCharMustFollowPrefixImmediately() {
        assertWindow("上周我们一起玩了棋", "2026-11-09", "2026-11-15")
        assertWindow("上周五个人在场", "2026-11-09", "2026-11-15")
        assertWindow("上周三我们去了海边", "2026-11-11", "2026-11-11")
        assertWindow("上周一下午", "2026-11-09", "2026-11-09")
        assertWindow("上周星期天", "2026-11-15", "2026-11-15")
        assertWindow("上星期六", "2026-11-14", "2026-11-14")
    }

    /** 「上周三」不能被「上周」吞成整周——优先级整张表就靠这条钉住。 */
    @Test
    fun qualifiedWeekdayWinsOverBareWeek() {
        val w = TimePhraseResolver.resolve("上周三", today)!!
        assertEquals(1, w.days, "上周三应当是单日窗口")
    }
}
