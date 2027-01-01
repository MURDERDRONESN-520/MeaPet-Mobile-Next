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

package com.meapet.mobile.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * 按天时间分隔条文案（移植 llz 1.9.0）的纯函数反证：
 * 同日 null / 今天 / 昨天 / 月日 / 跨年带年份 / 列表首条总给文案。
 */
class DayDividerTest {
    private val zone = ZoneId.of("UTC")

    // 钉死“今天”，测试不依赖系统时钟（否则每年 1 月 1 日“去年 12 月 31 日”会变成“昨天”）
    private val today = LocalDate.of(2027, 3, 1)

    private fun ts(date: LocalDate): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun ts(daysAgo: Long): Long = ts(today.minusDays(daysAgo))

    @Test
    fun `同一天返回null`() {
        assertNull(dayDividerLabel(ts(3), ts(3), zone, today))
        assertNull(dayDividerLabel(ts(0), ts(0), zone, today))
    }

    @Test
    fun `今天昨天与月日`() {
        assertEquals("今天", dayDividerLabel(ts(1), ts(0), zone, today))
        assertEquals("昨天", dayDividerLabel(ts(2), ts(1), zone, today))
        val twoDaysAgo = today.minusDays(2)
        assertEquals("${twoDaysAgo.monthValue}月${twoDaysAgo.dayOfMonth}日", dayDividerLabel(ts(3), ts(2), zone, today))
    }

    @Test
    fun `列表首条总给文案`() {
        // 首条（previousTs=null）即使是 3 天前也不为 null
        assert(dayDividerLabel(null, ts(3), zone, today) != null)
    }

    @Test
    fun `跨年带年份`() {
        // 去年 12 月 31 日距“今天”超过一天 → 带年份，而不是“昨天”
        val lastYearEnd = LocalDate.of(2026, 12, 31)
        val label = dayDividerLabel(null, ts(lastYearEnd), zone, today)
        assertEquals("2026年12月31日", label)
    }

    @Test
    fun `1月1日时去年12月31日显示昨天`() {
        // 跨年当天：昨天是上一年，但“昨天”优先于带年份格式
        val newYear = LocalDate.of(2027, 1, 1)
        val lastYearEnd = LocalDate.of(2026, 12, 31)
        assertEquals("昨天", dayDividerLabel(null, ts(lastYearEnd), zone, newYear))
    }
}
