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

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * 节日日历：把本地日期映射到「最具体的一个节日 + 温度曲线阶段」。
 *
 * 三层来源（人裁 2026-12-03 农历必选纳入）：
 * 1. 农历节日（[LunarFestivalDates]，2026–2035 静态表）；
 * 2. 固定公历节日（元旦/情人节/劳动节/儿童节/国庆/圣诞…）；
 * 3. 可算浮动节日（母亲节=5 月第 2 个周日、父亲节=6 月第 3 个周日、感恩节=11 月第 4 个周四）。
 *
 * phase 温度曲线：节前 3 天 [Phase.PRE]、当天 [Phase.DAY]、节后 2 天 [Phase.POST]。
 * 同一天可能落在多个节日的窗口内——按 [FESTIVAL_SPECIFICITY] 取**最具体**的一个
 * （DA「多条满足选条件更苛刻者」；除夕 > 春节前夜 > 冬季 的同款口径）。
 */
internal object FestivalCalendar {

    /** 节日具体度：数字越大越具体，同日多命中时取大者。 */
    private val FESTIVAL_SPECIFICITY = mapOf(
        "spring_festival" to 100,
        "mid_autumn" to 90,
        "dragon_boat" to 85,
        "lantern" to 82,
        "qixi" to 80,
        "new_year" to 70,
        "christmas" to 68,
        "valentine" to 66,
        "national_day" to 64,
        "labour_day" to 62,
        "children_day" to 60,
        "mother_day" to 55,
        "father_day" to 55,
        "thanksgiving" to 55,
    )

    /** 固定公历节日：月-日 → id。 */
    private val FIXED = mapOf(
        "01-01" to "new_year",
        "02-14" to "valentine",
        "05-01" to "labour_day",
        "06-01" to "children_day",
        "10-01" to "national_day",
        "12-25" to "christmas",
    )

    /** 当天命中的 (节日 id, phase)；取具体度最高者。 */
    fun festivalOn(date: LocalDate): Pair<String, Phase>? {
        val hits = mutableListOf<Pair<String, Phase>>()

        // ±3 天窗口内的农历节日（表是 公历日期 → id）
        for (offset in -3..2) {
            val d = date.plusDays(offset.toLong())
            LunarFestivalDates.festivalOn(d)?.let { id ->
                // date+offset 命中节日：offset<0 → 节日在 date 之前 → 当天是节后(POST)；
                // offset>0 → 节日在 date 之后 → 当天是节前(PRE)
                val phase = when {
                    offset < 0 -> Phase.POST
                    offset == 0 -> Phase.DAY
                    else -> Phase.PRE
                }
                hits += id to phase
            }
        }

        // 固定节日：±3 天窗口
        for (offset in -3..2) {
            val d = date.plusDays(offset.toLong())
            FIXED["%02d-%02d".format(d.monthValue, d.dayOfMonth)]?.let { id ->
                // date+offset 命中节日：offset<0 → 节日在 date 之前 → 当天是节后(POST)；
                // offset>0 → 节日在 date 之后 → 当天是节前(PRE)
                val phase = when {
                    offset < 0 -> Phase.POST
                    offset == 0 -> Phase.DAY
                    else -> Phase.PRE
                }
                hits += id to phase
            }
        }

        // 可算浮动节日：±3 天窗口
        for (offset in -3..2) {
            val d = date.plusDays(offset.toLong())
            floatingFestivalOn(d)?.let { id ->
                // date+offset 命中节日：offset<0 → 节日在 date 之前 → 当天是节后(POST)；
                // offset>0 → 节日在 date 之后 → 当天是节前(PRE)
                val phase = when {
                    offset < 0 -> Phase.POST
                    offset == 0 -> Phase.DAY
                    else -> Phase.PRE
                }
                hits += id to phase
            }
        }

        return hits.maxByOrNull { FESTIVAL_SPECIFICITY[it.first] ?: 0 }
    }

    /** 可算浮动节日（当年）。 */
    private fun floatingFestivalOn(date: LocalDate): String? {
        val y = date.year
        val motherDay = LocalDate.of(y, 5, 1).with(TemporalAdjusters.dayOfWeekInMonth(2, DayOfWeek.SUNDAY))
        val fatherDay = LocalDate.of(y, 6, 1).with(TemporalAdjusters.dayOfWeekInMonth(3, DayOfWeek.SUNDAY))
        val thanksgiving = LocalDate.of(y, 11, 1).with(TemporalAdjusters.dayOfWeekInMonth(4, DayOfWeek.THURSDAY))
        return when (date) {
            motherDay -> "mother_day"
            fatherDay -> "father_day"
            thanksgiving -> "thanksgiving"
            else -> null
        }
    }

    /** 时段粗分（与 DateTimeSource.periodOf 同口径）。 */
    fun periodOf(hour: Int): DayPeriod = when (hour) {
        in 5..7 -> DayPeriod.MORNING
        in 8..11 -> DayPeriod.MORNING
        12, 13 -> DayPeriod.NOON
        in 14..17 -> DayPeriod.AFTERNOON
        in 18..22 -> DayPeriod.EVENING
        else -> DayPeriod.NIGHT
    }

    fun seasonOf(date: LocalDate): Season = when (date.monthValue) {
        in 3..5 -> Season.SPRING
        in 6..8 -> Season.SUMMER
        in 9..11 -> Season.AUTUMN
        else -> Season.WINTER
    }
}
