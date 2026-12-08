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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 人改痕迹埋点的钉子：正文变没变是唯一判据；首次人改补基准；contentHash 是生成版
 * 指纹不跟人改走。序列化一侧钉旧 JSON（没有埋点键的年代）落默认值无损。
 */
class KnowledgeCardHumanEditTest {

    private val card = KnowledgeCard(
        date = "2026-11-19",
        content = "生成版正文",
        summary = "摘要",
        contentHash = knowledgeContentHash("生成版正文"),
    )

    @Test
    fun unchangedContentLeavesCardUntouched() {
        val out = applyHumanEdit(card, "生成版正文", now = 1_000)

        assertEquals(card, out)
        assertEquals(0L, out.editedAt)
        assertEquals("", out.originalContent)
    }

    @Test
    fun firstEditRecordsBaselineAndTime() {
        val out = applyHumanEdit(card, "人改后的正文", now = 2_000)

        assertEquals("人改后的正文", out.content)
        assertEquals(2_000L, out.editedAt)
        assertEquals("生成版正文", out.originalContent)
        // contentHash 是生成版判重指纹，不跟人改走
        assertEquals(card.contentHash, out.contentHash)
        // updatedAt 由 save 侧管，这里不动
        assertEquals(card.updatedAt, out.updatedAt)
    }

    @Test
    fun secondEditOnlyMovesTimestamp() {
        val first = applyHumanEdit(card, "第一手改", now = 2_000)
        val second = applyHumanEdit(first, "第二手改", now = 3_000)

        assertEquals(3_000L, second.editedAt)
        assertEquals("基准停在首次人改的改前全文", "生成版正文", second.originalContent)
    }

    @Test
    fun legacyRecordBaselineStartsAtFirstHumanEdit() {
        // 埋点之前落的老记录：originalContent 空，首次人改以当时内容补作基准
        val legacy = card.copy(originalContent = "", editedAt = 0L)
        val out = applyHumanEdit(legacy, "老记录的改文", now = 4_000)

        assertEquals("老记录的改文", out.content)
        assertEquals("基准=当时的改前全文", "生成版正文", out.originalContent)
    }

    @Test
    fun oldJsonWithoutEditMarkKeysDecodesWithDefaults() {
        val legacyJson = """
            [{"id":"k1","date":"2026-11-19","content":"旧档正文","summary":"","events":[],
              "source":"PET_SELF","origin":"DAILY_AUTO","status":"ACTIVE","contentHash":"h",
              "private":false,"updatedAt":5}]
        """.trimIndent()
        val cards = KnowledgeSerialization.decode(legacyJson)

        assertEquals(0L, cards.single().editedAt)
        assertEquals("", cards.single().originalContent)
        // 新代码编码带出埋点键，旧键不丢
        val reEncoded = KnowledgeSerialization.encode(cards)
        assertNotEquals(false, reEncoded.contains("editedAt"))
    }
}
