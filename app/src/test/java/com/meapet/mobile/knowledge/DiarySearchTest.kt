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
import org.junit.Assert.assertTrue
import org.junit.Test

/** 日记搜索：切开搜（词项+IDF+OR）、空日仅按日期命中。 */
class DiarySearchTest {

    private fun card(date: String, content: String, vararg events: String) = KnowledgeCard(
        date = date, content = content, summary = content.take(10),
        events = events.map { KnowledgeEvent(text = it) },
    )

    @Test
    fun `切词_中英与bigram`() {
        assertEquals(listOf("海边", "贝壳"), DiarySearch.tokenize("海边 贝壳"))
        assertEquals(listOf("今天", "天天", "天气"), DiarySearch.tokenize("今天天气"))
        assertEquals(listOf("auth"), DiarySearch.tokenize("auth"))
    }

    @Test
    fun `多词OR命中部分词也返回且全命中排前`() {
        val cards = listOf(
            card("2026-11-01", "海边捡贝壳", "散步"),
            card("2026-11-02", "贝壳放在桌上", "整理"),
            card("2026-11-03", "今天下雨"),
        )
        val res = DiarySearch.search(cards, "海边 贝壳")
        assertEquals(2, res.size) // OR：命中任一词
        assertEquals("2026-11-01", res[0].card.date) // 两词都命中排前
        assertEquals("2026-11-02", res[1].card.date) // 只命中贝壳排后
        assertTrue(res[0].matchedTerms.isNotEmpty())
    }

    @Test
    fun `事件文本与日期都可命中`() {
        val cards = listOf(
            card("2026-11-01", "今天记一笔", "海边散步"),
            card("2026-11-02", "另一天"),
        )
        assertTrue(DiarySearch.search(cards, "散步").any { it.card.date == "2026-11-01" }) // 事件文本
        assertTrue(DiarySearch.search(cards, "2026-11-02").any { it.card.date == "2026-11-02" }) // 日期
        assertTrue(DiarySearch.search(cards, "2026.11.02").any { it.card.date == "2026-11-02" }) // 点分日期
    }

    @Test
    fun `空日仅按完整日期精确命中`() {
        val idle = KnowledgeCard(
            id = "idle:2026-11-20", date = "2026-11-20",
            content = "今日无事。", summary = "今日无事",
        )
        // 完整日期（横杠/点分）命中
        assertEquals(1, DiarySearch.search(listOf(idle), "2026-11-20").size)
        assertEquals(1, DiarySearch.search(listOf(idle), "2026.11.20").size)
        // 部分日期不命中空日——防止乱输入"穿越"命中一堆空日
        assertTrue(DiarySearch.search(listOf(idle), "2026").isEmpty())
        assertTrue(DiarySearch.search(listOf(idle), "11").isEmpty())
        assertTrue(DiarySearch.search(listOf(idle), "20").isEmpty())
        assertTrue(DiarySearch.search(listOf(idle), "海边").isEmpty()) // 空日无正文
        // 路径穿越样式的乱输入：即便含数字也不该命中空日
        assertTrue(DiarySearch.search(listOf(idle), "../../../../tmp/s4.png").isEmpty())
        assertTrue(DiarySearch.search(listOf(idle), "查看 /tmp/2026 目录").isEmpty())
        // 真实日记不受此闸门影响：部分词仍可命中
        val real = card("2026-11-21", "跨版本测试记录")
        assertEquals(1, DiarySearch.search(listOf(real), "2026").size)
    }
}
