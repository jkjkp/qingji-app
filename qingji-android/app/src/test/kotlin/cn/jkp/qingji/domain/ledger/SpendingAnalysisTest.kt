package cn.jkp.qingji.domain.ledger

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SpendingAnalysisTest {
    private val today = LocalDate.of(2024, 3, 4)

    @Test fun monthAndYearEndAtTodayAndLastMonthIncludesLeapDay() {
        val last = TrendRange.LAST_MONTH.period(today)
        assertEquals(29L, last.days)
        assertEquals(today.minusDays(4), last.end)
        assertEquals(4L, TrendRange.THIS_MONTH.period(today).days)
        assertEquals(64L, TrendRange.THIS_YEAR.period(today).days)
        assertEquals(29L, last.previous.days)
        assertEquals(last.start.minusDays(1), last.previous.end)
    }

    @Test fun localDaysIncludeDstAndCustomBothEnds() {
        val zone = ZoneId.of("America/New_York")
        val days = TrendRange.CUSTOM.period(today, StatsPeriod(today, today.plusDays(6)))
        assertEquals(7L, days.days)
        assertEquals(167 * 3600000L, days.until(zone) - days.from(zone))
        assertEquals(days.from(zone), days.previous.until(zone))
        assertEquals(listOf(TrendGrain.DAY), TrendRange.CUSTOM.grains(1))
        assertEquals(listOf(TrendGrain.MONTH), TrendRange.CUSTOM.grains(365))
        assertEquals(listOf(TrendGrain.MONTH), TrendRange.THIS_YEAR.grains(1))
    }

    @Test fun missingWeekdayIsDifferentFromZeroAndAveragesIncludeQuietDates() {
        val spending = mapOf(today to 101L, today.minusDays(1) to 900L)
        val short = StatsPeriod(today, today.plusDays(1)).weekdays(spending)
        assertEquals(101L, short[0].average)
        assertEquals(0L, short[1].average)
        assertNull(short[6].average)
        val long = StatsPeriod(today, today.plusDays(7)).weekdays(spending)
        assertEquals(2L, long[0].count)
        assertEquals(51L, long[0].average)
        assertEquals(0L, long[6].total)
    }

    @Test fun percentagesRetainPrecisionAndHandleMissingBaseline() {
        assertEquals("33.3%", percentage(1, 3))
        assertEquals("<0.1%", percentage(1, Long.MAX_VALUE))
        assertEquals("100%", percentage(Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, averageFen(Long.MAX_VALUE, 1))
        assertFalse(spendingChange(235, 0, 7).contains("%"))
        assertEquals("较前 30 天 少支出 12.6%", spendingChange(874, 1000, 30))
        assertEquals("较前 7 天 多支出 50%", spendingChange(300, 200, 7))
    }

    @Test fun balancedDaysWithBillsCanStillBeOpened() {
        val next = today.plusDays(1)
        val days = listOf(TrendBucket(today, today, 0, 0), TrendBucket(next, next, 50, 50))
        assertEquals(1, TrendSeries(days, TrendGrain.DAY, StatsPeriod(today, next)).peakIndex(TrendMetric.NET))
    }

    @Test fun peaksFollowTheActiveMetric() {
        val buckets = listOf(TrendBucket(today, today, 310, 10), TrendBucket(today, today, 250, 450))
        val s = TrendSeries(buckets, TrendGrain.DAY, StatsPeriod(today, today))
        assertEquals(0, s.peakIndex(TrendMetric.EXPENSE))
        assertEquals(1, s.peakIndex(TrendMetric.INCOME))
        assertEquals(1, s.peakIndex(TrendMetric.COMPARE))
        assertEquals(0, s.peakIndex(TrendMetric.NET))
    }
}
