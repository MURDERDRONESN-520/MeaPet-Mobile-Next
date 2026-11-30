package com.meapet.mobile.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 通用文本检索（notes 与日记共用）：OR / CJK bigram / IDF 排序 / 门控。 */
class TextSearchTest {

    @Test
    fun `切词_CJK重叠bigram_英文整词`() {
        assertEquals(listOf("散步"), TextSearch.tokenize("散步"))
        assertEquals(listOf("今天", "天天", "天气"), TextSearch.tokenize("今天天气"))
        assertTrue("hello" in TextSearch.tokenize("hello world"))
    }

    @Test
    fun `OR召回_idf稀有词优先_gate过滤`() {
        val docs = listOf("a" to "海边散步", "b" to "海边贝壳", "c" to "山路")
        val hits = TextSearch.search(docs, "海边 贝壳")
        assertEquals(listOf("b", "a"), hits.map { it.id }) // b 命中2词排前，a 命中1词
        assertEquals(listOf("c"), TextSearch.search(docs, "山路").map { it.id })
        // gate：只允许 index 0
        assertEquals(listOf("a"), TextSearch.search(docs, "海边") { i, _ -> i == 0 }.map { it.id })
    }
}
