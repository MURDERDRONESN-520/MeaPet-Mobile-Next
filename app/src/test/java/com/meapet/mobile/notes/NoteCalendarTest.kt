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

package com.meapet.mobile.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 日历↔记事本联动反证（calendar-notes-linkage）：钉 noteDays 口径与 NotesPage.kt:215 逐字一致——
 * 只认 remindAt、含已完成、按系统时区落日；无 remindAt 不落日；重复日落同一天。
 */
class NoteCalendarTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun note(id: String, remindAt: Long?, done: Boolean = false, kind: NoteItem.Kind = NoteItem.Kind.BOOLEAN) =
        NoteItem(id = id, content = "c", kind = kind, done = done, remindAt = remindAt)

    @Test
    fun `只认remindAt落日无提醒的不落日`() {
        val d1 = Instant.parse("2026-12-06T02:00:00Z").atZone(zone).toLocalDate() // 上海 10:00
        val withRemind = note("a", Instant.parse("2026-12-06T02:00:00Z").toEpochMilli())
        val noRemind = note("b", null)
        assertEquals(setOf(d1), NoteCalendar.todoDays(listOf(withRemind, noRemind), zone))
        assertTrue("无 remindAt 不落日", d1 !in NoteCalendar.todoDays(listOf(noRemind), zone))
    }

    @Test
    fun `含已完成与未回填口径不受完成态影响`() {
        val done = note("done", Instant.parse("2026-12-06T02:00:00Z").toEpochMilli(), done = true)
        val fillDone = note("fill", Instant.parse("2026-12-07T02:00:00Z").toEpochMilli(),
            kind = NoteItem.Kind.FILL).copy(filled = "做了")
        val days = NoteCalendar.todoDays(listOf(done, fillDone), zone)
        assertEquals(2, days.size)
        assertTrue(LocalDate.of(2026, 12, 6) in days)
        assertTrue(LocalDate.of(2026, 12, 7) in days)
    }

    @Test
    fun `同一天多条去重且按系统时区落日边界`() {
        // UTC 16:00 = 上海次日 00:00——落日必须按 zone，不能按 UTC
        val t1 = Instant.parse("2026-12-06T16:00:00Z").toEpochMilli() // 上海 12-07 00:00
        val t2 = Instant.parse("2026-12-06T18:00:00Z").toEpochMilli() // 上海 12-07 02:00
        assertEquals(setOf(LocalDate.of(2026, 12, 7)), NoteCalendar.todoDays(listOf(note("a", t1), note("b", t2)), zone))
        assertEquals(setOf(LocalDate.of(2026, 12, 6)),
            NoteCalendar.todoDays(listOf(note("a", t1)), ZoneId.of("UTC")))
    }

    @Test
    fun `空列表落空集合`() {
        assertTrue(NoteCalendar.todoDays(emptyList(), zone).isEmpty())
    }

    // ── widget-calendar-todo-popup：dayNotes 与记事本待办区同口径（人裁「弹窗就是显示待办区」） ──
    private fun noteAt(
        id: String, createdAt: Long, remindAt: Long? = null, done: Boolean = false,
        kind: NoteItem.Kind = NoteItem.Kind.BOOLEAN,
    ) = NoteItem(id = id, content = "c", kind = kind, done = done, remindAt = remindAt, createdAt = createdAt)

    @Test
    fun `dayNotes有提醒按落日无提醒按createdAt落日`() {
        val d = LocalDate.of(2026, 12, 6)
        val withRemind = noteAt("a", createdAt = 0L, remindAt = Instant.parse("2026-12-06T02:00:00Z").toEpochMilli())
        val noRemind = noteAt("b", createdAt = Instant.parse("2026-12-06T03:00:00Z").toEpochMilli())
        assertEquals(
            listOf(withRemind, noRemind),
            NoteCalendar.dayNotes(listOf(withRemind, noRemind), d, today = LocalDate.of(2026, 12, 7), zone = zone),
        )
    }

    @Test
    fun `dayNotes今天额外收无提醒未完成但不收已完成`() {
        val today = LocalDate.of(2026, 12, 6)
        val older = Instant.parse("2026-12-01T02:00:00Z").toEpochMilli()
        val pending = noteAt("pending", createdAt = older)
        val done = noteAt("done", createdAt = older, done = true)
        assertEquals(listOf(pending), NoteCalendar.dayNotes(listOf(pending, done), today, today = today, zone = zone))
    }

    @Test
    fun `dayNotes与todoDays口径不同：无提醒条目不出黄字但进弹窗`() {
        val d = LocalDate.of(2026, 12, 6)
        val noRemind = noteAt("b", createdAt = Instant.parse("2026-12-06T03:00:00Z").toEpochMilli())
        assertTrue("黄字标贴只认 remindAt", d !in NoteCalendar.todoDays(listOf(noRemind), zone))
        assertEquals(
            "弹窗按待办区口径把它显示出来",
            listOf(noRemind),
            NoteCalendar.dayNotes(listOf(noRemind), d, today = LocalDate.of(2026, 12, 7), zone = zone),
        )
    }
}
