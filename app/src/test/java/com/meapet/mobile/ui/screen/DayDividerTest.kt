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
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 按天时间分隔条文案（移植 llz 1.9.0）的纯函数反证：
 * 同日 null / 今天 / 昨天 / 月日 / 跨年带年份 / 列表首条总给文案。
 */
class DayDividerTest {
    private val zone = ZoneId.of("UTC")
    private val today = ZonedDateTime.now(zone).toLocalDate()

    private fun ts(daysAgo: Long): Long =
        today.minusDays(daysAgo).atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun `同一天返回null`() {
        assertNull(dayDividerLabel(ts(3), ts(3), zone))
        assertNull(dayDividerLabel(ts(0), ts(0), zone))
    }

    @Test
    fun `今天昨天与月日`() {
        assertEquals("今天", dayDividerLabel(ts(1), ts(0), zone))
        assertEquals("昨天", dayDividerLabel(ts(2), ts(1), zone))
        // 2 天前仍在年内 → M月D日
        val twoDaysAgo = today.minusDays(2)
        if (twoDaysAgo.year == today.year) {
            assertEquals("${twoDaysAgo.monthValue}月${twoDaysAgo.dayOfMonth}日", dayDividerLabel(ts(3), ts(2), zone))
        }
    }

    @Test
    fun `列表首条总给文案`() {
        // 首条（previousTs=null）即使是 3 天前也不为 null
        assert(dayDividerLabel(null, ts(3), zone) != null)
    }

    @Test
    fun `跨年带年份`() {
        // 构造一个必然跨年、且绝非今天/昨天的日期：400 天前（恒早于上一年，避开 1 月 1 日
        // 「去年 12 月 31 日恰好是昨天」时实现优先返回「昨天」的日期炸弹）
        val old = today.minusDays(400)
        val tsOld = old.atStartOfDay(zone).toInstant().toEpochMilli()
        val label = dayDividerLabel(null, tsOld, zone)
        assertEquals("${old.year}年${old.monthValue}月${old.dayOfMonth}日", label)
    }
}
