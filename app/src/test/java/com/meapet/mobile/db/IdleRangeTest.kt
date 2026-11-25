package com.meapet.mobile.db

import org.junit.Assert.assertEquals
import org.junit.Test

/** 空日区间：合并连续日期 + 补录时挖掉某日拆段（存储层轻量表的纯判据）。 */
class IdleRangeTest {

    @Test
    fun `merge 把连续日期合成一段`() {
        val dates = (1..5).map { "2026-11-%02d".format(it) } + "2026-11-10" + "2026-11-11"
        val ranges = IdleRangeRow.merge(dates)
        assertEquals(2, ranges.size)
        assertEquals("2026-11-01" to "2026-11-05", ranges[0].startDate to ranges[0].endDate)
        assertEquals("2026-11-10" to "2026-11-11", ranges[1].startDate to ranges[1].endDate)
    }

    @Test
    fun `minusDay 挖中间拆两段`() {
        val range = IdleRangeRow("2026-11-01", "2026-11-05")
        val parts = IdleRangeRow.minusDay(range, "2026-11-03")
        assertEquals(2, parts.size)
        assertEquals("2026-11-01" to "2026-11-02", parts[0].startDate to parts[0].endDate)
        assertEquals("2026-11-04" to "2026-11-05", parts[1].startDate to parts[1].endDate)
    }

    @Test
    fun `minusDay 挖端点只剩一段_挖唯一日返回空`() {
        val range = IdleRangeRow("2026-11-01", "2026-11-03")
        assertEquals(
            listOf(IdleRangeRow("2026-11-02", "2026-11-03")),
            IdleRangeRow.minusDay(range, "2026-11-01"),
        )
        val single = IdleRangeRow("2026-11-01", "2026-11-01")
        assertEquals(emptyList<IdleRangeRow>(), IdleRangeRow.minusDay(single, "2026-11-01"))
        // 不在区间内原样返回
        assertEquals(listOf(range), IdleRangeRow.minusDay(range, "2026-12-01"))
    }

    @Test
    fun `365 天空日合成一段`() {
        val dates = generateSequence(java.time.LocalDate.parse("2025-11-26")) { it.plusDays(1) }
            .takeWhile { !it.isAfter(java.time.LocalDate.parse("2026-11-24")) }
            .map { it.toString() }.toList()
        assertEquals(364, dates.size)
        val ranges = IdleRangeRow.merge(dates)
        assertEquals(1, ranges.size)
        assertEquals("2025-11-26" to "2026-11-24", ranges[0].startDate to ranges[0].endDate)
    }
}
