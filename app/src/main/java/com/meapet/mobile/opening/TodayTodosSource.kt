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
