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
import com.meapet.mobile.knowledge.KnowledgeStore
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** 旧记忆→日记迁移：同日聚合、已有日记追加、跨日分组。 */
class MemoryToDiaryMigrationTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun ts(day: LocalDate, hour: Long) = day.atTime(hour.toInt(), 0).atZone(zone).toInstant().toEpochMilli()

    private class FakeMem(val items: MutableList<MemoryItem> = mutableListOf()) : MemoryStore {
        override suspend fun getAll() = items.toList()
        // 迁移只用 getAll；其余抛错以暴露误用
        override suspend fun save(item: MemoryItem) = item
        override suspend fun saveAll(items: List<MemoryItem>) = Unit
        override suspend fun applyChanges(upserts: List<MemoryItem>, deleteIds: Collection<String>) = Unit
        override suspend fun findById(id: String) = null
        override suspend fun getByType(type: com.meapet.mobile.memory.MemoryType) = emptyList<MemoryItem>()
        override suspend fun getPersonaFacts(maxCount: Int) = emptyList<MemoryItem>()
        override suspend fun search(query: String) = emptyList<MemoryItem>()
        override suspend fun getRelevant(userInput: String, maxCount: Int) = emptyList<MemoryItem>()
        override suspend fun markAccessed(ids: Collection<String>) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun deleteAll(ids: Collection<String>) = Unit
        override suspend fun clear() = Unit
        override suspend fun getStats() = com.meapet.mobile.memory.MemoryStats(0, 0, 0, 0)
        override suspend fun trimCache() = Unit
        override suspend fun loadFromDisk() = Unit
        override suspend fun replaceWith(text: String) = null
        override suspend fun restoreAll(items: List<MemoryItem>) = Unit
        override suspend fun exportText() = null
        override fun hasCipherStoredData() = false
    }

    private class FakeKnow(val cards: MutableMap<String, KnowledgeCard> = mutableMapOf()) : KnowledgeStore {
        override suspend fun byDate(d: String) = cards[d]
        override suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard? {
            val prev = cards.put(card.date, card); return prev
        }
        override suspend fun retrievable() = cards.values.toList()
        override suspend fun all() = cards.values.toList()
        override suspend fun findById(id: String) = cards.values.firstOrNull { it.id == id }
        override suspend fun inDateRange(a: String, b: String) = cards.values.filter { it.date in a..b }
        override suspend fun save(card: KnowledgeCard) { cards[card.date] = card }
        override suspend fun touchEventHit(eventId: String, nowMs: Long) = Unit
        override suspend fun replaceWith(text: String) = null
        override suspend fun restoreAll(items: List<KnowledgeCard>) = Unit
        override suspend fun clearAll(): Int {
            val n = cards.size
            cards.clear()
            return n
        }
        override suspend fun clearedOn(): LocalDate? = null
        override suspend fun setClearedOn(day: LocalDate?) = Unit
        override suspend fun exportText() = null
        override suspend fun loadFromDisk() = Unit
        override fun hasCipherStoredData() = false
    }

    @Test
    fun `同日多条聚合_跨日分组`() = runTest {
        val d = LocalDate.of(2026, 12, 1)
        val mem = FakeMem(mutableListOf(
            MemoryItem("1", "A", createdAt = ts(d, 8)),
            MemoryItem("2", "B", createdAt = ts(d, 9)),
            MemoryItem("3", "C", createdAt = ts(d.plusDays(1), 10)),
        ))
        val know = FakeKnow()
        val n = MemoryToDiaryMigration(mem, know, zone).migrate()
        assertEquals(2, n)
        val card = know.cards["2026-12-01"]!!
        assertEquals("A\nB\n", card.content)
        assertEquals(MemoryToDiaryMigration.SUMMARY, card.summary)
        assertEquals(listOf("A", "B"), card.events.map { it.text })
        assertEquals("C\n", know.cards["2026-12-02"]!!.content)
    }

    @Test
    fun `已有当天日记_追加而不覆盖`() = runTest {
        val d = LocalDate.of(2026, 12, 1)
        val mem = FakeMem(mutableListOf(MemoryItem("1", "新记忆", createdAt = ts(d, 9))))
        val existing = KnowledgeCard(date = "2026-12-01", content = "原有日记\n", summary = "原摘要")
        val know = FakeKnow(mutableMapOf("2026-12-01" to existing))
        MemoryToDiaryMigration(mem, know, zone).migrate()
        val card = know.cards["2026-12-01"]!!
        assertEquals("原有日记\n新记忆\n", card.content)
        assertEquals("原摘要", card.summary) // 摘要不动
        assertTrue(card.events.any { it.text == "新记忆" })
    }
}
