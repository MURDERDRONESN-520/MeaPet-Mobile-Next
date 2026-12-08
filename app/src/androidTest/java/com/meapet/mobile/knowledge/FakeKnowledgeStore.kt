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

package com.meapet.mobile.knowledge

/**
 * 内存假库（androidTest 共用）：插入序即返回序（老→新），与真库 rowid 序同形。
 * 装机轮测试绝不写用户真库——检索/嵌入的端到端读数都拿它当库。
 */
internal class FakeKnowledgeStore : KnowledgeStore {
    val byId = LinkedHashMap<String, KnowledgeCard>()

    override suspend fun retrievable(): List<KnowledgeCard> =
        byId.values.filter { it.status == CardStatus.ACTIVE }

    override suspend fun all(): List<KnowledgeCard> = byId.values.toList()

    override suspend fun findById(id: String): KnowledgeCard? = byId[id]

    override suspend fun byDate(isoDate: String): KnowledgeCard? =
        byId.values.firstOrNull { it.date == isoDate }

    override suspend fun inDateRange(fromInclusive: String, toInclusive: String): List<KnowledgeCard> =
        byId.values.filter { it.status == CardStatus.ACTIVE && it.date >= fromInclusive && it.date <= toInclusive }
            .sortedBy { it.date }

    override suspend fun save(card: KnowledgeCard) { byId[card.id] = card }

    override suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard? {
        val prev = byDate(card.date)
        // 真契约是按日整条替换：换下的旧记录必须离场，不是并存
        if (prev != null) byId.remove(prev.id)
        byId[card.id] = card
        return prev
    }

    override suspend fun touchEventHit(eventId: String, nowMs: Long) {
        for ((k, card) in byId) {
            if (card.events.any { it.id == eventId }) {
                byId[k] = card.copy(
                    events = card.events.map {
                        if (it.id == eventId) it.copy(lastHitAt = nowMs, hitCount = it.hitCount + 1) else it
                    },
                )
                return
            }
        }
    }

    override suspend fun replaceWith(text: String): List<KnowledgeCard>? = null

    override suspend fun restoreAll(items: List<KnowledgeCard>) { items.forEach { byId[it.id] = it } }

    override suspend fun clearAll(): Int {
        val n = byId.size
        byId.clear()
        return n
    }

    override suspend fun clearedOn(): java.time.LocalDate? = null

    override suspend fun loadFromDisk() {}

    override suspend fun exportText(): String? = null

    override fun hasCipherStoredData(): Boolean = false
}
