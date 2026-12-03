package com.meapet.mobile.opening

import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 日守卫的「领取」语义（daily-opening-story）：放行即落盘，落盘在发起生成之前——
 * API 失败、进程崩溃都不当天重跑，不双花 API（与日记补记「失败不记账」相反）。
 * 跨天判定用注入的 today，验本地日期变更即算新的一天。
 */
class DailyOpeningRunGuardTest {

    private class Ledger {
        var lastDate: String = ""
        val writes = mutableListOf<String>()
    }

    private fun guard(ledger: Ledger, today: () -> LocalDate) = DailyOpeningRunGuard(
        lastDate = { ledger.lastDate },
        markRun = { date ->
            ledger.lastDate = date
            ledger.writes += date
        },
        today = today,
    )

    @Test
    fun firstAcquireOfDayMarksRunAndReturnsDate() = runTest {
        val ledger = Ledger()
        val g = guard(ledger) { LocalDate.of(2026, 12, 3) }

        val acquired = g.acquireToday()
        assertEquals(LocalDate.of(2026, 12, 3), acquired)
        assertEquals("放行即落盘（先记账后生成）", listOf("2026-12-03"), ledger.writes)
    }

    @Test
    fun secondAcquireSameDayIsBlocked() = runTest {
        val ledger = Ledger()
        val g = guard(ledger) { LocalDate.of(2026, 12, 3) }

        g.acquireToday()
        assertNull("同一天只放行一次", g.acquireToday())
        assertEquals("第二次不重复记账", 1, ledger.writes.size)
        assertTrue(g.alreadyRanToday())
    }

    @Test
    fun newLocalDateIsAllowedEvenAfterFailureWasNotRecordedTwice() = runTest {
        val ledger = Ledger()
        var today = LocalDate.of(2026, 12, 3)
        val g = guard(ledger) { today }

        g.acquireToday()
        assertNull(g.acquireToday())

        // 跨天：本地日期变更即算新的一天（人裁 2026-12-01）
        today = LocalDate.of(2026, 12, 4)
        assertEquals(LocalDate.of(2026, 12, 4), g.acquireToday())
        assertEquals(listOf("2026-12-03", "2026-12-04"), ledger.writes)
    }

    @Test
    fun staleLastDateFromPreviousRunDoesNotBlockToday() = runTest {
        val ledger = Ledger().apply { lastDate = "2026-11-30" }
        val g = guard(ledger) { LocalDate.of(2026, 12, 3) }
        assertEquals(LocalDate.of(2026, 12, 3), g.acquireToday())
    }

    @Test
    fun alreadyRanTodayIsFalseBeforeFirstRun() = runTest {
        val ledger = Ledger()
        val g = guard(ledger) { LocalDate.of(2026, 12, 3) }
        assertFalse(g.alreadyRanToday())
    }
}
