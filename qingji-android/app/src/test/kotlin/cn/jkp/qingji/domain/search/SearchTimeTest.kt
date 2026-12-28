package cn.jkp.qingji.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SearchTimeTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun window(filter: TimeFilter, today: String): Pair<LocalDate, LocalDate> {
        val millis = LocalDateTime.parse("${today}T10:00").atZone(zone).toInstant().toEpochMilli()
        val window = filter.window(millis, zone)
        return Instant.ofEpochMilli(window.startMs).atZone(zone).toLocalDate() to
            Instant.ofEpochMilli(window.endMs).atZone(zone).toLocalDate()
    }

    @Test
    fun weekWindowsStartOnMonday() {
        val today = LocalDate.parse("2026-12-10")
        val monday = today.minusDays(today.dayOfWeek.value - 1L)
        assertEquals(DayOfWeek.MONDAY, monday.dayOfWeek)
        assertEquals(monday to monday.plusWeeks(1), window(TimeFilter(TimePreset.THIS_WEEK), "2026-12-10"))
        assertEquals(monday.minusWeeks(1) to monday, window(TimeFilter(TimePreset.LAST_WEEK), "2026-12-10"))
    }

    @Test
    fun weekWindowCrossesYearBoundary() {
        // 2027-01-01 是周五，本周应从 2026-12-28 起算。
        val today = LocalDate.parse("2027-01-01")
        assertEquals(DayOfWeek.FRIDAY, today.dayOfWeek)
        assertEquals(LocalDate.parse("2026-12-28") to LocalDate.parse("2027-01-04"), window(TimeFilter(TimePreset.THIS_WEEK), "2027-01-01"))
    }

    @Test fun upcomingTaskRangesRollOverTheYear() {
        assertEquals(LocalDate.parse("2027-01-01") to LocalDate.parse("2027-01-02"),
            window(TimeFilter(TimePreset.TOMORROW), "2026-12-31"))
        assertEquals(LocalDate.parse("2027-01-04") to LocalDate.parse("2027-01-11"),
            window(TimeFilter(TimePreset.NEXT_WEEK), "2026-12-31"))
    }

    @Test fun dueConflictsDoNotExcludeTodayOrCompleted() {
        val now = LocalDateTime.parse("2026-12-10T10:00").atZone(zone).toInstant().toEpochMilli()
        fun conflict(status: TodoStatus, preset: TimePreset?) =
            SearchFilters(time = preset?.let { TimeFilter(it) }, todoStatus = status, noDeadline = preset == null)
                .taskConflict(now, zone)
        assertTrue(conflict(TodoStatus.OVERDUE, null) != null)
        assertTrue(conflict(TodoStatus.OVERDUE, TimePreset.TOMORROW) != null)
        assertTrue(conflict(TodoStatus.IN_PROGRESS, TimePreset.YESTERDAY) != null)
        assertNull(conflict(TodoStatus.OVERDUE, TimePreset.TODAY))
        assertNull(conflict(TodoStatus.DONE, null))
        assertNull(conflict(TodoStatus.OPEN, TimePreset.YESTERDAY))
    }

    @Test
    fun monthAndYearWindowsEndExclusive() {
        assertEquals(LocalDate.parse("2026-12-01") to LocalDate.parse("2027-01-01"), window(TimeFilter(TimePreset.THIS_MONTH), "2026-12-10"))
        assertEquals(LocalDate.parse("2026-11-01") to LocalDate.parse("2026-12-01"), window(TimeFilter(TimePreset.LAST_MONTH), "2026-12-10"))
        assertEquals(LocalDate.parse("2026-01-01") to LocalDate.parse("2027-01-01"), window(TimeFilter(TimePreset.THIS_YEAR), "2026-12-10"))
        assertEquals(LocalDate.parse("2026-12-09") to LocalDate.parse("2026-12-10"), window(TimeFilter(TimePreset.YESTERDAY), "2026-12-10"))
        assertEquals(LocalDate.parse("2026-12-10") to LocalDate.parse("2026-12-11"), window(TimeFilter(TimePreset.TODAY), "2026-12-10"))
    }

    @Test
    fun customRangeIncludesBothEnds() {
        val filter = TimeFilter(TimePreset.CUSTOM, LocalDate.parse("2026-12-05"), LocalDate.parse("2026-12-07"))
        assertEquals(LocalDate.parse("2026-12-05") to LocalDate.parse("2026-12-08"), window(filter, "2026-12-10"))
    }

    @Test
    fun valueLabelShowsOnlyTheChosenRange() {
        assertEquals("本周", TimeFilter(TimePreset.THIS_WEEK).valueLabel())
        assertEquals("12/5–12/7", TimeFilter(TimePreset.CUSTOM, LocalDate.parse("2026-12-05"), LocalDate.parse("2026-12-07")).valueLabel())
    }

    @Test
    fun amountBoundsParseToFen() {
        assertEquals(500L, parseAmountBound("5"))
        assertEquals(550L, parseAmountBound("5.5"))
        assertEquals(555L, parseAmountBound(" 5.55 "))
        assertEquals(0L, parseAmountBound("0"))
        assertNull(parseAmountBound("  "))
        for (invalid in listOf("abc", "-5", "1.234", "1,5")) {
            try {
                parseAmountBound(invalid)
                fail("accepted $invalid")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun amountRangeLabelKeepsOneOpenEnd() {
        assertEquals("≥¥5", AmountRange(minFen = 500).label())
        assertEquals("≤¥20", AmountRange(maxFen = 2000).label())
        assertEquals("¥5–¥20", AmountRange(500, 2000).label())
        assertTrue(AmountRange().isEmpty)
    }
}
