package cn.jkp.qingji.domain.ledger

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class TrendMetric { EXPENSE, INCOME, COMPARE, NET }

enum class TrendGrain { DAY, WEEK, MONTH }

enum class TrendRange { WEEK, MONTH, QUARTER, YEAR, THIS_MONTH, LAST_MONTH, THIS_YEAR, CUSTOM }

data class StatsPeriod(val start: LocalDate, val end: LocalDate) {
    init { require(start <= end) }
    val days: Long get() = ChronoUnit.DAYS.between(start, end) + 1
    val previous: StatsPeriod get() = StatsPeriod(start.minusDays(days), start.minusDays(1))
    fun from(zone: ZoneId) = start.atStartOfDay(zone).toInstant().toEpochMilli()
    fun until(zone: ZoneId) = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

fun TrendRange.period(today: LocalDate, custom: StatsPeriod? = null): StatsPeriod {
    val first = today.withDayOfMonth(1)
    return when (this) {
        TrendRange.WEEK -> StatsPeriod(today.minusDays(6), today)
        TrendRange.MONTH -> StatsPeriod(today.minusDays(29), today)
        TrendRange.QUARTER -> StatsPeriod(today.minusDays(89), today)
        TrendRange.YEAR -> StatsPeriod(today.minusDays(364), today)
        TrendRange.THIS_MONTH -> StatsPeriod(first, today)
        TrendRange.LAST_MONTH -> StatsPeriod(first.minusMonths(1), first.minusDays(1))
        TrendRange.THIS_YEAR -> StatsPeriod(today.withDayOfYear(1), today)
        TrendRange.CUSTOM -> requireNotNull(custom)
    }
}

fun TrendRange.grains(days: Long): List<TrendGrain> = when {
    this == TrendRange.THIS_YEAR || days > 120 -> listOf(TrendGrain.MONTH)
    days > 31 -> listOf(TrendGrain.WEEK, TrendGrain.MONTH)
    days > 7 -> listOf(TrendGrain.DAY, TrendGrain.WEEK)
    else -> listOf(TrendGrain.DAY)
}

fun List<TrendGrain>.coerce(grain: TrendGrain) = grain.takeIf { it in this } ?: first()

/** Minimal entry view, so bucketing stays testable without Room types. */
data class TrendSample(val occurredTime: Long, val income: Boolean, val amountFen: Long)

data class TrendBucket(val start: LocalDate, val end: LocalDate, val expense: Long, val income: Long) {
    fun value(metric: TrendMetric): Long = when (metric) {
        TrendMetric.EXPENSE -> expense
        TrendMetric.INCOME -> income
        TrendMetric.COMPARE -> maxOf(expense, income) // height of the pair
        TrendMetric.NET -> income - expense
    }

    val hasEntries: Boolean get() = expense != 0L || income != 0L
}

data class TrendSeries(
    val buckets: List<TrendBucket>,
    val grain: TrendGrain,
    val period: StatsPeriod,
) {
    fun peakIndex(metric: TrendMetric): Int =
        buckets.indices.maxBy {
            val bucket = buckets[it]
            if (bucket.hasEntries) kotlin.math.abs(bucket.value(metric)) else -1L
        }

    /** Both lines share one axis, so the scale comes from the taller series. */
    val peak: Long get() = buckets.maxOfOrNull { maxOf(it.expense, it.income) } ?: 0L

    val isEmpty: Boolean get() = buckets.none { it.hasEntries }
}

/** Natural week/month alignment, but the first and last readouts cover only selected days. */
fun trendSeries(
    samples: List<TrendSample>,
    period: StatsPeriod,
    grain: TrendGrain,
    zone: ZoneId,
): TrendSeries {
    val (startDate, endDate) = period
    val firstStart = when (grain) {
        TrendGrain.DAY -> startDate
        TrendGrain.WEEK -> startDate.minusDays((startDate.dayOfWeek.value - 1).toLong())
        TrendGrain.MONTH -> YearMonth.from(startDate).atDay(1)
    }
    val starts = buildList {
        var cursor = firstStart
        while (cursor <= endDate) {
            add(cursor)
            cursor = when (grain) {
                TrendGrain.DAY -> cursor.plusDays(1)
                TrendGrain.WEEK -> cursor.plusWeeks(1)
                TrendGrain.MONTH -> cursor.plusMonths(1)
            }
        }
    }
    val totals = Array(starts.size) { LongArray(2) }
    samples.forEach { sample ->
        val date = Instant.ofEpochMilli(sample.occurredTime).atZone(zone).toLocalDate()
        if (date < startDate || date > endDate) return@forEach
        val index = when (grain) {
            TrendGrain.DAY -> ChronoUnit.DAYS.between(startDate, date)
            TrendGrain.WEEK -> ChronoUnit.DAYS.between(firstStart, date) / 7
            TrendGrain.MONTH -> ChronoUnit.MONTHS.between(YearMonth.from(firstStart), YearMonth.from(date))
        }.toInt()
        if (index in totals.indices) totals[index][if (sample.income) 1 else 0] += sample.amountFen
    }
    val buckets = starts.mapIndexed { index, start ->
        val end = when (grain) {
            TrendGrain.DAY -> start
            TrendGrain.WEEK -> start.plusDays(6)
            TrendGrain.MONTH -> start.plusMonths(1).minusDays(1)
        }
        TrendBucket(maxOf(start, startDate), minOf(end, endDate), totals[index][0], totals[index][1])
    }
    return TrendSeries(buckets, grain, period)
}

/**
 * Lazy-list index of the day section that heads [day], given entry dates in display order.
 * The host emits [base] fixed items before the sections, then one head plus its rows per date.
 */
fun daySectionIndex(dates: List<LocalDate>, day: LocalDate, base: Int): Int? {
    var index = base
    var current: LocalDate? = null
    for (date in dates) {
        if (date != current) {
            current = date
            if (date == day) return index
            index++
        }
        index++
    }
    return null
}

/**
 * Lazy-list index of the day section that heads [day] from pre-grouped `(date, rowCount)` sections,
 * using the same layout contract as [daySectionIndex]: [base] fixed items, then one head plus its rows per day.
 */
fun groupedDaySectionIndex(sections: List<Pair<LocalDate, Int>>, day: LocalDate, base: Int): Int? {
    var index = base
    for ((date, size) in sections) {
        if (date == day) return index
        index += 1 + size
    }
    return null
}
