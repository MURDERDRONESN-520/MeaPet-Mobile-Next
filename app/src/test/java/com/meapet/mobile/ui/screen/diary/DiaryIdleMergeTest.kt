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

package com.meapet.mobile.ui.screen.diary

import com.meapet.mobile.diary.DiaryBackfill
import com.meapet.mobile.knowledge.KnowledgeCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 空白日合并：连续空日压成一行带计数，今天即使空也单独显示，展开态逐日可达。 */
class DiaryIdleMergeTest {

    private fun idle(date: String) = KnowledgeCard(
        date = date, content = DiaryBackfill.IDLE_PROSE, summary = DiaryBackfill.IDLE_SUMMARY,
    )
    private fun real(date: String) = KnowledgeCard(
        date = date, content = "今天去海边捡贝壳，风很大。", summary = "海边",
    )

    @Test
    fun `连续空日合并成一行且有计数`() {
        val days = listOf(
            real("2026-11-24"), idle("2026-11-23"), idle("2026-11-22"), idle("2026-11-21"),
        )
        val rows = foldDiaryRows(days, today = "2026-11-25")

        assertEquals(2, rows.size)
        assertTrue(rows[0] is DiaryRow.Day)
        val range = rows[1] as DiaryRow.IdleRange
        assertEquals(3, range.days.size)
        assertEquals("2026-11-21", range.start) // 较早
        assertEquals("2026-11-23", range.end)   // 较晚
    }

    @Test
    fun `今天即使是空日也不折叠`() {
        val days = listOf(idle("2026-11-25"), idle("2026-11-24"), idle("2026-11-23"))
        val rows = foldDiaryRows(days, today = "2026-11-25")

        assertEquals(2, rows.size)
        assertTrue("今天单独成 Day 行", rows[0] is DiaryRow.Day)
        assertEquals("2026-11-25", (rows[0] as DiaryRow.Day).card.date)
        assertEquals(2, (rows[1] as DiaryRow.IdleRange).days.size)
    }

    @Test
    fun `人改过的无事卡不算空日`() {
        val edited = idle("2026-11-20").copy(editedAt = 123L)
        assertTrue("editedAt>0 不是空日", !DiaryBackfill.isIdle(edited))
        val rows = foldDiaryRows(listOf(edited, idle("2026-11-19")), today = "2026-11-25")
        assertEquals(2, rows.size)
        assertTrue(rows[0] is DiaryRow.Day)
        assertTrue(rows[1] is DiaryRow.IdleRange)
    }

    @Test
    fun `有内容日打断空日区间`() {
        val days = listOf(idle("2026-11-24"), real("2026-11-23"), idle("2026-11-22"))
        val rows = foldDiaryRows(days, today = "2026-11-25")
        assertEquals(3, rows.size)
        assertTrue(rows[1] is DiaryRow.Day)
    }
}
