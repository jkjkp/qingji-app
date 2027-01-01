package cn.jkp.qingji.domain.calendar

import java.time.LocalDate

private val names = listOf("", "正", "二", "三", "四", "五", "六", "七", "八", "九", "十", "冬", "腊")
private val digits = "十一二三四五六七八九"

fun monthName(month: Int, leap: Boolean = false) = (if (leap) "闰" else "") + names[month] + "月"
fun dayName(day: Int): String = when (day) {
    0 -> "月末"
    10 -> "初十"
    20 -> "二十"
    30 -> "三十"
    else -> "初十廿"[day / 10].toString() + digits[day % 10]
}

data class LunarMonth(val year: Int, val month: Int, val leap: Boolean, val start: LocalDate, val length: Int) {
    val name get() = monthName(month, leap)
    fun date(day: Int): LocalDate {
        require(day in 1..length) { "${year}年$name 只有 $length 天" }
        return start.plusDays(day - 1L)
    }
}

data class LunarDay(val month: LunarMonth, val day: Int) {
    val label get() = month.name + dayName(day)
    val festival get() = when {
        month.leap -> null
        month.month == 12 && day == month.length -> "除夕"
        else -> when (month.month * 100 + day) {
            101 -> "春节"
            115 -> "元宵"
            505 -> "端午"
            707 -> "七夕"
            815 -> "中秋"
            909 -> "重阳"
            1208 -> "腊八"
            else -> null
        }
    }
    val shortLabel get() = festival ?: if (day == 1) month.name else dayName(day)
}

/** 公历自然日与中国农历对照。仅通知投递阶段涉及手机时区。 */
object LunarCalendar {
    val first = LocalDate.of(1901, 1, 1)
    val last = LocalDate.of(2100, 12, 31)
    const val RANGE_ERROR = "农历支持公历 1901 至 2100 年"
    private val months = buildList {
        var start = LocalDate.of(1900, 1, 31)
        lunarYears.forEachIndexed { index, code ->
            val leap = code and 15
            var bits = code shr 4
            for (number in 1..12) {
                repeat(if (number == leap) 2 else 1) {
                    val length = 29 + (bits and 1)
                    add(LunarMonth(index + 1900, number, it == 1, start, length))
                    bits = bits shr 1
                    start = start.plusDays(length.toLong())
                }
            }
        }
    }
    private val byYear = months.groupBy { it.year }
    fun year(year: Int) = byYear[year].orEmpty()
    private fun index(date: LocalDate) = months.binarySearchBy(date) { it.start }.let {
        if (it >= 0) it else -it - 2
    }

    fun from(date: LocalDate): LunarDay? {
        if (date !in first..last) return null
        val month = months[index(date)]
        return LunarDay(month, (date.toEpochDay() - month.start.toEpochDay()).toInt() + 1)
    }

    fun toDate(year: Int, month: Int, day: Int, leap: Boolean = false): LocalDate {
        require(year in 1900..2100) { RANGE_ERROR }
        val row = year(year).singleOrNull { it.month == month && it.leap == leap }
        require(row != null) { "指定年份没有这个农历月份，请核对闰月" }
        return row.date(day).also { require(it in first..last) { RANGE_ERROR } }
    }

    internal fun startingAt(from: LocalDate): Sequence<LunarMonth> {
        if (from > last) return emptySequence()
        return months.subList(index(maxOf(first, from)), months.size).asSequence()
    }
}
