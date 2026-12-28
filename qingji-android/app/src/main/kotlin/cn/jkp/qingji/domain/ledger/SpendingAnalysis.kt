package cn.jkp.qingji.domain.ledger

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs

fun averageFen(total: Long, days: Long): Long =
    total.toBigDecimal().divide(days.toBigDecimal(), 0, RoundingMode.HALF_UP).longValueExact()

/** Format the ratio of exact sums without rounding a small nonzero change down to "0%". */
fun percentage(part: Long, whole: Long): String {
    if (whole <= 0) return "—"
    val value = part.toBigDecimal().movePointRight(2).divide(whole.toBigDecimal(), 1, RoundingMode.HALF_UP)
    return when {
        value.signum() == 0 && part > 0 -> "<0.1%"
        value == BigDecimal("100.0") && part < whole -> ">99.9%"
        else -> value.stripTrailingZeros().toPlainString() + "%"
    }
}

fun spendingChange(expense: Long, previous: Long, days: Long): String {
    val prefix = "较前 $days 天"
    return when {
        previous == 0L -> "前 $days 天无支出，暂无对比"
        expense == previous -> "$prefix 支出持平"
        else -> {
            val direction = if (expense > previous) "多支出" else "少支出"
            "$prefix $direction " + percentage(abs(expense - previous), previous)
        }
    }
}

data class WeekdaySpending(val day: DayOfWeek, val count: Long, val total: Long) {
    val average: Long? = if (count == 0L) null else averageFen(total, count)
}

fun StatsPeriod.weekdays(expenseByDay: Map<LocalDate, Long>): List<WeekdaySpending> {
    val totals = LongArray(7)
    expenseByDay.forEach { (date, amount) ->
        if (date in start..end) totals[date.dayOfWeek.ordinal] += amount
    }
    return DayOfWeek.entries.map { day ->
        val offset = (day.ordinal - start.dayOfWeek.ordinal + 7) % 7
        val count = days / 7 + if (offset < days % 7) 1 else 0
        WeekdaySpending(day, count, totals[day.ordinal])
    }
}
