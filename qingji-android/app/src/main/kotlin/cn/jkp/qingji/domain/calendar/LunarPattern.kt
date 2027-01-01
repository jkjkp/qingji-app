package cn.jkp.qingji.domain.calendar

import java.time.LocalDate

enum class LeapPolicy(val label: String) {
    REGULAR("仅普通月"), BOTH("含闰月"), LEAP("仅闰月"), PREFER_LEAP("有闰月优先闰月")
}

/** month=0 表示每个农历月，day=0 表示月末。除夕取当年最后一个十二月的月末。 */
data class LunarPattern(
    val month: Int, val leap: LeapPolicy, val clamp: Boolean = false,
) {
    init {
        require(month in 0..12 && (month != 0 || leap in listOf(LeapPolicy.REGULAR, LeapPolicy.BOTH))) {
            "请核对农历月份和闰月处理方式"
        }
    }
    val monthly get() = month == 0
    val tag get() = "L1:$month:${leap.name}:" + if (clamp) "LAST" else "SKIP"

    private fun daysIn(row: LunarMonth, days: Set<Int>): List<Int> {
        if (!monthly && row.month != month) return emptyList()
        val use = when (leap) {
            LeapPolicy.REGULAR -> !row.leap
            LeapPolicy.BOTH -> true
            LeapPolicy.LEAP -> row.leap
            LeapPolicy.PREFER_LEAP -> row.leap || LunarCalendar.year(row.year).none { it.month == month && it.leap }
        }
        if (!use) return emptyList()
        return days.map { if (it == 0 || clamp && it > row.length) row.length else it }
            .filter { it <= row.length }.distinct().sorted()
    }

    fun matches(date: LocalDate, days: Set<Int>): Boolean {
        val value = LunarCalendar.from(date) ?: return false
        return value.day in daysIn(value.month, days)
    }

    fun dates(from: LocalDate, end: LocalDate?, days: Set<Int>): Sequence<LocalDate> {
        val until = minOf(end ?: LunarCalendar.last, LunarCalendar.last)
        return LunarCalendar.startingAt(from).takeWhile { it.start <= until }
            .flatMap { row -> daysIn(row, days).map(row::date) }
            .filter { it >= from && it >= LunarCalendar.first && it <= until }
    }

    fun label(days: Set<Int>): String {
        if (month == 12 && days == setOf(0) && leap == LeapPolicy.PREFER_LEAP) return "每年除夕"
        val period = if (monthly) "每月农历" else "每年农历" + monthName(month)
        val policies = buildList {
            if (monthly || leap != LeapPolicy.REGULAR) add(leap.label)
            if (30 in days) add(if (clamp) "小月按月末" else "小月跳过")
        }
        return period + days.sorted().joinToString("、", transform = ::dayName) +
            if (policies.isEmpty()) "" else policies.joinToString("，", "（", "）")
    }

    companion object {
        fun parse(tag: String): LunarPattern {
            val parts = tag.split(':')
            require(parts.size == 4 && parts[0] == "L1" && parts[3] in listOf("LAST", "SKIP"))
            return LunarPattern(parts[1].toInt(), LeapPolicy.valueOf(parts[2]), parts[3] == "LAST")
        }
    }
}
