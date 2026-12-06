package com.meapet.mobile.notes

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 记事本 → 日历的待办日期投影（calendar-notes-linkage）。
 *
 * 口径与 `NotesPage.kt:215` **逐字一致**：`notes.mapNotNull { remindAt?.let { dateOf(it) } }.toSet()`——
 * 只认 remindAt、含已完成（联动＝同一份可见性，不过滤 done）、按系统时区落日。
 * 抽成纯函数供主界面 widget 与 JVM 反证共用，避免两处口径漂移。
 */
object NoteCalendar {
    fun todoDays(notes: List<NoteItem>, zone: ZoneId = ZoneId.systemDefault()): Set<LocalDate> =
        notes.mapNotNull { n -> n.remindAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } }.toSet()
}
