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

package com.meapet.mobile.opening

import com.meapet.mobile.notes.NoteItem
import com.meapet.mobile.notes.NoteStore
import java.time.LocalDate
import java.time.ZoneId

/**
 * 今天的待办源（notes-todo 是 daily-opening-story 的前置，人裁 2026-12-01）。
 *
 * 取「remindAt 或 createdAt 落在当天」的条目——日历语义下这就是今天的事。
 * 已完成的也带上并标出来：模型可以提「那件事你已经做了」，比只报未做完的更符合「回归今天」。
 */
class TodayTodosSource(
    private val store: NoteStore,
    private val maxItems: Int = 12,
) : OpeningContextSource {

    override val id: String = ID

    override suspend fun contribute(date: LocalDate, zone: ZoneId): List<OpeningSnippet> {
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return store.inRange(from, to)
            .sortedBy { it.remindAt ?: it.createdAt }
            .take(maxItems)
            .map { note -> OpeningSnippet(LABEL, describe(note, zone)) }
    }

    private fun describe(note: NoteItem, zone: ZoneId): String {
        val state = when {
            !note.isDone && note.remindAt != null ->
                "未完成，约定时刻 ${TIME_FMT.withZone(zone).format(java.time.Instant.ofEpochMilli(note.remindAt))}"
            !note.isDone -> "未完成"
            note.kind == NoteItem.Kind.FILL && !note.filled.isNullOrBlank() -> "已完成：${note.filled}"
            else -> "已完成"
        }
        return "${note.content}（$state）"
    }

    companion object {
        const val ID = "today-todos"
        const val LABEL = "今天的待办"
        private val TIME_FMT = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    }
}
