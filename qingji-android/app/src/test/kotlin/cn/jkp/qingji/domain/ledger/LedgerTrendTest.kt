package cn.jkp.qingji.domain.ledger

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class LedgerTrendTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val end = LocalDate.of(2026, 12, 10)

    private fun at(date: String, hour: Int = 12) =
        LocalDateTime.parse("${date}T${"%02d".format(hour)}:00").atZone(zone).toInstant().toEpochMilli()

    private fun sample(date: String, fen: Long, income: Boolean = false) =
        TrendSample(at(date), income, fen)

    @Test fun dayGrainKeepsOneSlotPerDayEndingToday() {
        val series = trendSeries(emptyList(), TrendRange.MONTH.period(end), TrendGrain.DAY, zone)
        assertEquals(30, series.buckets.size)
        assertEquals(LocalDate.of(2026, 11, 11), series.buckets.first().start)
        assertEquals(end, series.buckets.last().start)
        assertTrue(series.isEmpty)
    }

    @Test fun dayGrainSplitsExpenseAndIncomePerDay() {
        val series = trendSeries(
            listOf(
                sample("2026-12-10", 3850),
                sample("2026-12-10", 1200, income = true),
                sample("2026-12-10", 150),
                sample("2026-12-09", 999),
            ),
            TrendRange.MONTH.period(end), TrendGrain.DAY, zone,
        )
        val last = series.buckets.last()
        assertEquals(4000, last.expense)
        assertEquals(1200, last.income)
        // 结余 runs income minus expense, so this day overspent by 2800 and the curve dips below zero.
        assertEquals(-2800, last.value(TrendMetric.NET))
        assertEquals(999, series.buckets[series.buckets.lastIndex - 1].expense)
        assertEquals(4000, series.peak)
    }

    @Test fun samplesOutsideTheRangeAreDropped() {
        val series = trendSeries(
            listOf(sample("2026-11-10", 5000), sample("2026-12-11", 7000), sample("2026-12-10", 100)),
            TrendRange.MONTH.period(end), TrendGrain.DAY, zone,
        )
        assertEquals(100, series.buckets.sumOf { it.expense })
    }

    @Test fun weekGrainStartsOnMonday() {
        // 2026-11-11 is a Wednesday, so the first slot starts on Monday 2026-11-09 — but the range
        // starts on 11-11, so the 11-09 sample is outside it and the first slot only holds 11-15.
        val series = trendSeries(
            listOf(sample("2026-11-09", 100), sample("2026-11-15", 200), sample("2026-11-16", 400)),
            TrendRange.MONTH.period(end), TrendGrain.WEEK, zone,
        )
        assertEquals(5, series.buckets.size)
        assertEquals(LocalDate.of(2026, 11, 11), series.buckets.first().start)
        assertEquals(200, series.buckets.first().expense)
        assertEquals(400, series.buckets[1].expense)
    }

    @Test fun monthGrainCrossesTheYearBoundary() {
        val series = trendSeries(
            listOf(sample("2025-12-20", 100), sample("2026-01-03", 200), sample("2026-12-10", 400)),
            TrendRange.YEAR.period(end), TrendGrain.MONTH, zone,
        )
        assertEquals(13, series.buckets.size)
        assertEquals(LocalDate.of(2025, 12, 11), series.buckets.first().start)
        assertEquals(100, series.buckets.first().expense)
        assertEquals(200, series.buckets[1].expense)
        assertEquals(400, series.buckets.last().expense)
    }

    @Test fun singleSlotRangeStillProducesOneBucket() {
        val series = trendSeries(listOf(sample("2026-12-10", 700)), TrendRange.WEEK.period(end), TrendGrain.MONTH, zone)
        assertEquals(1, series.buckets.size)
        assertEquals(700, series.buckets.single().expense)
        assertEquals(700, series.peak)
    }

    @Test fun daySectionIndexCountsHeadsAndRows() {
        val dates = listOf(
            LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 10),
            LocalDate.of(2026, 12, 9),
            LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8),
        )
        assertEquals(4, daySectionIndex(dates, LocalDate.of(2026, 12, 10), base = 4))
        assertEquals(7, daySectionIndex(dates, LocalDate.of(2026, 12, 9), base = 4))
        assertEquals(9, daySectionIndex(dates, LocalDate.of(2026, 12, 8), base = 4))
        assertNull(daySectionIndex(dates, LocalDate.of(2026, 12, 7), base = 4))
    }

    @Test fun groupedDaySectionIndexMatchesFlattenedDates() {
        val sections = listOf(
            LocalDate.of(2026, 12, 10) to 2,
            LocalDate.of(2026, 12, 9) to 1,
            LocalDate.of(2026, 12, 8) to 3,
        )
        assertEquals(1, groupedDaySectionIndex(sections, LocalDate.of(2026, 12, 10), base = 1))
        assertEquals(4, groupedDaySectionIndex(sections, LocalDate.of(2026, 12, 9), base = 1))
        assertEquals(6, groupedDaySectionIndex(sections, LocalDate.of(2026, 12, 8), base = 1))
        assertNull(groupedDaySectionIndex(sections, LocalDate.of(2026, 12, 7), base = 1))
    }

    @Test fun rangeOnlyOffersReadableGrains() {
        // A single point or 365 three-dp columns are not charts, so those pairings never appear.
        assertEquals(listOf(TrendGrain.DAY), TrendRange.WEEK.grains(7))
        assertEquals(listOf(TrendGrain.DAY, TrendGrain.WEEK), TrendRange.MONTH.grains(30))
        assertEquals(listOf(TrendGrain.WEEK, TrendGrain.MONTH), TrendRange.QUARTER.grains(90))
        assertEquals(listOf(TrendGrain.MONTH), TrendRange.YEAR.grains(365))
    }

    @Test fun switchingRangeCoercesIllegalGrain() {
        assertEquals(TrendGrain.MONTH, TrendRange.YEAR.grains(365).coerce(TrendGrain.DAY))
        assertEquals(TrendGrain.WEEK, TrendRange.QUARTER.grains(90).coerce(TrendGrain.DAY))
        assertEquals(TrendGrain.DAY, TrendRange.WEEK.grains(7).coerce(TrendGrain.WEEK))
        // Legal grains survive untouched.
        assertEquals(TrendGrain.WEEK, TrendRange.MONTH.grains(30).coerce(TrendGrain.WEEK))
    }

    @Test fun weeklyReadoutClipsBothEnds() {
        val period = TrendRange.QUARTER.period(end)
        val weeks = trendSeries(emptyList(), period, TrendGrain.WEEK, zone)
        assertEquals(period.start, weeks.buckets.first().start)
        assertEquals(period.end, weeks.buckets.last().end)
        assertEquals(90L, weeks.buckets.sumOf { StatsPeriod(it.start, it.end).days })
    }
}
