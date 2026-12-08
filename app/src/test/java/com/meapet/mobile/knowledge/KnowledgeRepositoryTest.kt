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

import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * 知识库存储器的 JVM 单测（临时目录，android.util.Log 靠 `isReturnDefaultValues` 兜掉）。
 *
 * 重点不在 CRUD，而在三条会静默丢数据的路口：重启后读不读得回、
 * 同一天重跑会不会攒出两篇、坏包会不会把在用的表打成空。
 */
class KnowledgeRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** v3 天记录：`date` 必填是主键；默认给一条与正文同文的事件，检索面不为空。 */
    private fun card(
        id: String,
        date: String = "2026-11-17",
        content: String = "正文",
        status: CardStatus = CardStatus.ACTIVE,
        events: List<KnowledgeEvent>? = null,
    ) = KnowledgeCard(
        id = id,
        date = date,
        content = content,
        status = status,
        events = events ?: listOf(KnowledgeEvent(id = "e-$id", text = content)),
    )

    @Test
    fun persistThenReloadRoundTrip() = runTest {
        val dir = tmp.newFolder()
        KnowledgeRepository(dir).save(
            card(
                "a", "2026-11-17", content = "去了海边",
                events = listOf(KnowledgeEvent(id = "e-a", text = "看了海", tags = listOf("海边"))),
            )
        )

        val reloaded = KnowledgeRepository(dir).retrievable()
        assertEquals(1, reloaded.size)
        assertEquals("去了海边", reloaded.first().content)
        // 事件列表是检索面真值，必须原样往返（id/文本/tags 一并验）
        assertEquals(listOf("e-a"), reloaded.first().events.map { it.id })
        assertEquals("看了海", reloaded.first().events.single().text)
        assertEquals(listOf("海边"), reloaded.first().events.single().tags)
    }

    /** 补记必须幂等：同一天重跑是替换，不是攒第二篇。 */
    @Test
    fun saveForDateReplacesSameDayAndReturnsPrevious() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        assertNull(repo.saveForDate(card("a", "2026-11-17", content = "第一版")))
        val previous = repo.saveForDate(card("b", "2026-11-17", content = "第二版"))
        assertNotNull(previous)
        assertEquals("a", previous!!.id)
        assertEquals(1, repo.all().size)
        assertEquals("第二版", repo.byDate("2026-11-17")?.content)
    }

    @Test
    fun draftNeverReachRetrieval() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(card("live"))
        repo.save(card("wip", status = CardStatus.DRAFT))
        assertEquals(listOf("live"), repo.retrievable().map { it.id })
        assertEquals(2, repo.all().size)
    }

    /** ISO 定长日期的字典序＝时间序，闭区间两端都要含进来。 */
    @Test
    fun dateRangeIsInclusiveOnBothEnds() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        listOf("2026-11-08", "2026-11-11", "2026-11-15", "2026-11-16").forEach {
            repo.save(card("d-$it", it))
        }
        val week = repo.inDateRange("2026-11-09", "2026-11-15")
        assertEquals(listOf("2026-11-11", "2026-11-15"), week.map { it.date })
    }

    /** 命中埋点落**事件**上（v3 检索单位），且不许惊动天记录的 `updatedAt`。 */
    @Test
    fun hitCountingPersistsOnEvent() = runTest {
        val dir = tmp.newFolder()
        val repo = KnowledgeRepository(dir)
        repo.save(card("a", events = listOf(KnowledgeEvent(id = "e1", text = "正文"))))
        repo.touchEventHit("e1", nowMs = 1_000L)
        repo.touchEventHit("e1", nowMs = 2_000L)

        val reloaded = KnowledgeRepository(dir).findById("a")!!
        val event = reloaded.events.single { it.id == "e1" }
        assertEquals(2, event.hitCount)
        assertEquals(2_000L, event.lastHitAt)

        val before = repo.findById("a")!!
        repo.touchEventHit("e1", nowMs = 3_000L)
        assertEquals(
            before.updatedAt, repo.findById("a")!!.updatedAt,
            "埋点是元数据，不该 bump 天记录 updatedAt",
        )
    }

    /** 坏包必须原地拒绝：校验在换内存之前，否则一个坏导入就把在用的表打成空。 */
    @Test
    fun importOfUnparseablePayloadChangesNothing() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(card("keep", "2026-11-17"))
        assertNull(repo.replaceWith("{not a list"))
        assertEquals(listOf("keep"), repo.all().map { it.id })
    }

    @Test
    fun importReplaceAndRollback() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        repo.save(card("old", "2026-11-16"))
        val payload = kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(KnowledgeCard.serializer()),
            listOf(card("new", "2026-11-17", content = "换进来的"))
        )
        val previous = assertNotNull(repo.replaceWith(payload))
        assertEquals(listOf("old"), previous.map { it.id })
        assertEquals(listOf("new"), repo.all().map { it.id })

        repo.restoreAll(previous)
        assertEquals(listOf("old"), repo.all().map { it.id })
    }

    @Test
    fun backupFileIsNullBeforeFirstWrite() = runTest {
        val repo = KnowledgeRepository(tmp.newFolder())
        assertNull(repo.backupFile())
        repo.save(card("a"))
        assertNotNull(repo.backupFile())
    }
}
