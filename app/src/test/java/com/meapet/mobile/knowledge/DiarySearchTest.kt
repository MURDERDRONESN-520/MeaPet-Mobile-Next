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
    fun `空日仅按日期命中`() {
        val idle = KnowledgeCard(
            id = "idle:2026-11-20", date = "2026-11-20",
            content = "今日无事。", summary = "今日无事",
        )
        val res = DiarySearch.search(listOf(idle), "2026-11-20")
        assertEquals(1, res.size)
        assertTrue(res[0].isIdle)
        assertTrue(DiarySearch.search(listOf(idle), "海边").isEmpty()) // 空日无正文，不该命中
    }
}
