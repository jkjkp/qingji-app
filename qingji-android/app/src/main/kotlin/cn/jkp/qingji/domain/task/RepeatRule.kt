package cn.jkp.qingji.domain.task

import java.time.*
import cn.jkp.qingji.domain.calendar.LunarPattern
import cn.jkp.qingji.domain.calendar.LunarCalendar

enum class PeriodKind(val label: String) {
    DAILY("每天"), WEEKLY("每周"), MONTHLY("每月"), YEARLY("每年")
}

data class RepeatRule(
    val period: PeriodKind,
    val anchor: LocalDate,
    val days: Set<Int> = emptySet(),
    val times: Set<LocalTime> = emptySet(),
    val end: LocalDate? = null,
    val quota: Int? = null,
    val lunar: LunarPattern? = null,
) {
    init {
        require(quota == null || (quota > 0 && period != PeriodKind.DAILY && times.isEmpty() && days.isEmpty())) { "配额仅支持每周、月、年，不能同时指定日期或时刻" }
        require(end == null || !end.isBefore(anchor)) { "结束日不能早于首次日期" }
        val max = when(period) { PeriodKind.WEEKLY -> 7; PeriodKind.MONTHLY -> 31; else -> 0 }
        if (lunar != null) {
            require(period == (if (lunar.monthly) PeriodKind.MONTHLY else PeriodKind.YEARLY) && quota == null)
            require(anchor in LunarCalendar.first..LunarCalendar.last && (end == null || end <= LunarCalendar.last)) { LunarCalendar.RANGE_ERROR }
            require(days.isNotEmpty() && (lunar.monthly || days.size == 1) && days.all { it in 0..30 }) { "请指定农历日期" }
        } else require(days.all { it in 1..max }) { "重复日期超出周期" }
        require(times.all { it.second == 0 && it.nano == 0 }) { "时间应精确到分钟" }
    }

    fun cycle(date: LocalDate) = when(period) {
        PeriodKind.WEEKLY -> date.with(DayOfWeek.MONDAY)
        PeriodKind.MONTHLY -> date.withDayOfMonth(1)
        PeriodKind.YEARLY -> date.withDayOfYear(1)
        PeriodKind.DAILY -> date
    }

    fun nextCycle(date: LocalDate) = cycle(date).plus(1,when(period) {
        PeriodKind.WEEKLY -> java.time.temporal.ChronoUnit.WEEKS
        PeriodKind.MONTHLY -> java.time.temporal.ChronoUnit.MONTHS
        PeriodKind.YEARLY -> java.time.temporal.ChronoUnit.YEARS
        PeriodKind.DAILY -> java.time.temporal.ChronoUnit.DAYS
    })

    fun quotaDate(today: LocalDate, count: Int): LocalDate? {
        val day = if (count >= requireNotNull(quota)) nextCycle(today) else maxOf(today,anchor)
        return day.takeIf { end == null || day <= end }
    }

    fun matches(date: LocalDate): Boolean {
        if (date < anchor || end != null && date > end) return false
        if (lunar != null) return lunar.matches(date, days)
        return when (period) {
            PeriodKind.DAILY -> true
            PeriodKind.WEEKLY -> date.dayOfWeek.value in days.ifEmpty { setOf(1) }
            PeriodKind.MONTHLY -> date.dayOfMonth in days.ifEmpty { setOf(1) }
            PeriodKind.YEARLY -> MonthDay.from(date) == MonthDay.from(anchor)
        }
    }

    fun slots(date: LocalDate): List<String> {
        if (quota != null || !matches(date)) return emptyList()
        return times.sorted().map { "$date $it" }.ifEmpty { listOf(date.toString()) }
    }

    fun next(from: LocalDate, done: Set<String>): LocalDate? {
        if (quota != null) return quotaDate(from,0)
        var date = maxOf(from,anchor)
        if (lunar != null) return lunar.dates(date, end, days).firstOrNull { day -> slots(day).any { it !in done } }
        // 2 月 29 日跨过不闰的世纪年，最长间隔八年。
        repeat(8 * 366 + 1 + done.size * 366) {
            if (end != null && date > end) return null
            if (slots(date).any { it !in done }) return date
            date = date.plusDays(1)
        }
        return null
    }

    val label get() = lunar?.label(days) ?: period.label

    fun encode() = listOf(lunar?.tag ?: period.name,anchor,days.sorted().joinToString(","),times.sorted().joinToString(","),end ?: "",quota ?: "").joinToString("|")

    /** 任务活动、周视图和对话共用有限的规则描述，不展开无限重复日期。 */
    internal fun description() = buildString {
        append(label)
        quota?.let { append(" $it 次") }
        if (period == PeriodKind.WEEKLY && quota == null) {
            append(days.ifEmpty { setOf(1) }.sorted().joinToString("、") { "一二三四五六日"[it - 1].toString() })
        }
        if (lunar == null && period == PeriodKind.MONTHLY && quota == null) {
            append(days.ifEmpty { setOf(1) }.sorted().joinToString("、", postfix = "日"))
        }
        if (times.isNotEmpty()) append(times.sorted().joinToString("、", prefix = " "))
        append(" · ${anchor} 起")
        end?.let { append(" 至 $it") }
        lunar?.dates(anchor, end, days)?.take(3)?.joinToString("、")?.let { append(" · 计划 $it") }
    }

    companion object {
        fun decode(raw: String): RepeatRule {
            val parts = raw.split('|')
            fun values(index: Int) = parts[index].split(',').filter { it.isNotEmpty() }
            val lunar = parts.first().takeIf { it.startsWith("L1:") }?.let(LunarPattern::parse)
            if (lunar != null) require(parts.size == 6 && parts.last().isEmpty()) { "请检查农历重复规则" }
            val period = when (lunar?.monthly) {
                null -> PeriodKind.valueOf(parts[0])
                true -> PeriodKind.MONTHLY
                false -> PeriodKind.YEARLY
            }
            return RepeatRule(period,LocalDate.parse(parts[1]),values(2).map(String::toInt).toSet(),
                values(3).map(LocalTime::parse).toSet(),parts[4].takeIf(String::isNotEmpty)?.let(LocalDate::parse),parts.getOrNull(5)?.takeIf(String::isNotEmpty)?.toInt(), lunar)
        }
    }
}
