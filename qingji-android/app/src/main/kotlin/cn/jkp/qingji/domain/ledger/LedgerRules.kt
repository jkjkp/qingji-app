package cn.jkp.qingji.domain.ledger

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

fun parseAmountFen(text: String): Long {
    val value = text.trim()
    require(value.matches(Regex("[0-9]+(\\.[0-9]{1,2})?"))) { "金额须为正数，最多两位小数" }
    val fen = try { BigDecimal(value).movePointRight(2).longValueExact() }
        catch (_: ArithmeticException) { throw IllegalArgumentException("金额过大") }
    require(fen > 0) { "金额必须大于零" }
    return fen
}

fun money(fen: Long): String = BigDecimal.valueOf(fen, 2).toPlainString()

/**
 * 展示层千分位：1234567.89 → 1,234,567.89，保留负号。
 * 输入、存储、备份、模型口径仍使用 [money]，不要把展示格式写回业务数据。
 */
fun displayMoney(fen: Long): String {
    val plain = money(fen)
    val negative = plain.startsWith("-")
    val body = if (negative) plain.substring(1) else plain
    val dot = body.indexOf('.')
    val whole = if (dot >= 0) body.substring(0, dot) else body
    val fraction = if (dot >= 0) body.substring(dot) else ""
    val grouped = whole.reversed().chunked(3).joinToString(",").reversed()
    return (if (negative) "-" else "") + grouped + fraction
}

fun currentMonth(now: Long, zone: ZoneId = ZoneId.systemDefault()): YearMonth =
    YearMonth.from(Instant.ofEpochMilli(now).atZone(zone))

fun monthBounds(month: YearMonth, zone: ZoneId): Pair<Long, Long> =
    month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() to
        month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

fun occurredTime(date: String, time: String, zone: ZoneId): Long {
    require(date.isNotBlank() && time.isNotBlank()) { "请选择发生日期和具体时间" }
    return LocalDate.parse(date).atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
}
