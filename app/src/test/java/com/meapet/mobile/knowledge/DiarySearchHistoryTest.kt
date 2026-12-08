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

/**
 * 搜索历史反证测试（diary-recent-search）：钉「查询词历史」语义——
 * 提交时记录、重复提到最前、≤10 上限、往返不丢、单删/全清、不存结果。
 */
class DiarySearchHistoryTest {

    @Test
    fun `提交查询记录query词且空白空词不入库`() {
        val h = DiarySearchHistory.record(emptyList(), "  海边  ")
        assertEquals(listOf("海边"), h)
        assertEquals("去空白后入库", h, DiarySearchHistory.record(h, "  "))
        assertTrue(DiarySearchHistory.record(listOf("a"), " \n ").isEmpty().not())
        assertEquals(listOf("a"), DiarySearchHistory.record(listOf("a"), " \n "))
    }

    @Test
    fun `重复词提到最前不重复且上限十条`() {
        var h = emptyList<String>()
        for (i in 1..12) h = DiarySearchHistory.record(h, "q$i")
        assertEquals("上限截断为10", 10, h.size)
        assertEquals(listOf("q12"), h.take(1))
        h = DiarySearchHistory.record(h, "q5")
        assertEquals("重复词提到最前", "q5", h.first())
        assertEquals("不重复", 10, h.size)
        assertEquals(1, h.count { it == "q5" })
    }

    @Test
    fun `编解码往返不丢且健壮于脏数据`() {
        val h = listOf("海边", "贝壳", "2026-11-20")
        val raw = DiarySearchHistory.encode(h)
        assertEquals(h, DiarySearchHistory.decode(raw))
        assertEquals(emptyList<String>(), DiarySearchHistory.decode(null))
        assertEquals(emptyList<String>(), DiarySearchHistory.decode(""))
        // 外部写坏：空段/重复/超上限 → 读回清洗
        val dirty = listOf("a", "", "  ", "a", "b").joinToString("\u0000")
        assertEquals(listOf("a", "b"), DiarySearchHistory.decode(dirty))
    }

    @Test
    fun `单删只删一条全清空列表`() {
        val h = listOf("海边", "贝壳", "海边".reversed())
        assertEquals(listOf("海边", "边海"), DiarySearchHistory.remove(h, "贝壳"))
        assertEquals(emptyList<String>(), DiarySearchHistory.remove(emptyList(), "x"))
    }

    @Test
    fun `历史只存query词不含结果快照`() {
        // 结果由 DiarySearch.search 实时重算；历史里只有查询词，没有结果文本/ id。
        val raw = DiarySearchHistory.encode(DiarySearchHistory.record(emptyList(), "海边"))
        assertTrue(raw.contains("海边"))
        assertTrue("不得含结果态字段", !raw.contains("{") && !raw.contains("card"))
    }
}
