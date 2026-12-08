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

    /**
     * 某天的待办条目（widget-calendar-todo-popup，人裁 2026-12-07「弹窗就是显示记事本的待办区」）。
     *
     * 口径与 `NotesPage.kt:248-251` **逐字一致**：`remindAt` 落该日 或 无 `remindAt` 者按 `createdAt` 落该日；
     * 今天（[today]）还额外收「无 remindAt 且未完成」的全部条目（不漏当天随手记下的事）。
     * 抽成纯函数供记事本待办区与 widget 弹窗共用，避免两处口径漂移。
     *
     * 注意与 [todoDays] 口径**不同**：黄字标贴只认 remindAt、含已完成；这里按待办区口径，
     * 两者是两套语义——标「哪天有事」，弹窗列「那天全部相关条目」，不必一致。
     */
    fun dayNotes(
        notes: List<NoteItem>,
        selected: LocalDate,
        today: LocalDate = LocalDate.now(ZoneId.systemDefault()),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<NoteItem> = notes.filter { n ->
        val day = n.remindAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            ?: Instant.ofEpochMilli(n.createdAt).atZone(zone).toLocalDate()
        day == selected || (n.remindAt == null && selected == today && !n.isDone)
    }
}
