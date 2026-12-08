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

package com.meapet.mobile.diary

import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeStore
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemorySerialization
import com.meapet.mobile.memory.MemoryStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 旧记忆 → 日记的一次性迁移（旧记忆系统整套废止的数据去处）。
 *
 * 规则（人裁）：按 [MemoryItem.createdAt] 的本地日期分组，同一天多条记忆 A/B/C/D：
 * - content = "A\nB\nC\nD\n"（只取正文逐行拼接，末尾换行）
 * - summary = "记忆转日记"（新卡片；已有当天日记则不动原摘要）
 * - events = [A, B, C, D]（每条记忆一个事件，text=正文、occurredAt=createdAt）
 * 已有当天日记 → 在 content 末尾追加、events 追加（不覆盖）。
 */
class MemoryToDiaryMigration(
    private val memoryStore: MemoryStore,
    private val knowledgeStore: KnowledgeStore,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    companion object {
        const val SUMMARY = "记忆转日记"
    }

    /** @return 迁移的日记天数（写入/追加的卡片数）。 */
    suspend fun migrate(): Int = mergeItems(memoryStore.getAll())

    /**
     * 从备份包里的旧记忆 JSON 直接迁移（导入路径）：解出记忆文本 → 同样的按日合并进日记，
     * **不写回记忆库**（记忆系统已废止）。@throws 文本不可解析时抛出，由导入侧处置。
     */
    suspend fun migrateFrom(text: String): Int = mergeItems(MemorySerialization.decode(text))

    private suspend fun mergeItems(memories: List<MemoryItem>): Int {
        if (memories.isEmpty()) return 0
        val byDate = memories.groupBy { dateOf(it.createdAt) }
        byDate.forEach { (date, items) -> mergeDay(date, items) }
        return byDate.size
    }

    private suspend fun mergeDay(date: String, items: List<MemoryItem>) {
        // 稳定排序：同日按创建时间升序，保证 A/B/C/D 顺序确定
        val ordered = items.sortedBy { it.createdAt }
        val addText = ordered.joinToString("\n", postfix = "\n") { it.content }
        val newEvents = ordered.map { m ->
            KnowledgeEvent(text = m.content, occurredAt = m.createdAt, tags = m.keywords)
        }
        val existing = knowledgeStore.byDate(date)
        if (existing == null) {
            knowledgeStore.saveForDate(
                KnowledgeCard(
                    date = date,
                    content = addText,
                    summary = SUMMARY,
                    events = newEvents,
                    source = com.meapet.mobile.knowledge.CardSource.USER_CARD,
                    origin = com.meapet.mobile.knowledge.CardOrigin.PASTED,
                    status = com.meapet.mobile.knowledge.CardStatus.ACTIVE,
                )
            )
        } else {
            knowledgeStore.saveForDate(
                existing.copy(
                    content = existing.content + addText,
                    events = existing.events + newEvents,
                )
            )
        }
    }

    private fun dateOf(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
}
