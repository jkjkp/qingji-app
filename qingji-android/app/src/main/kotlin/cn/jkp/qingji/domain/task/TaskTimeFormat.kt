package cn.jkp.qingji.domain.task

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

private val WEEK_CHARS = listOf("一", "二", "三", "四", "五", "六", "日")
private fun weekChar(date: LocalDate): String = WEEK_CHARS[date.dayOfWeek.value - 1]

private fun shortDate(date: LocalDate, today: LocalDate): String =
    if (date.year == today.year) "${date.monthValue}/${date.dayOfMonth}"
    else "${date.year}/${date.monthValue}/${date.dayOfMonth}"

private fun activeDayLabel(date: LocalDate, today: LocalDate): String = when {
    date == today -> "今天"
    date == today.plusDays(1) -> "明天"
    date == today.minusDays(1) -> "昨天"
    !date.isBefore(today) && date.isBefore(today.plusWeeks(2)) -> "周${weekChar(date)}"
    else -> shortDate(date, today)
}

private fun overdueDayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "今天"
    today.minusDays(1) -> "昨天"
    else -> if (date.year == today.year) "${date.monthValue}/${date.dayOfMonth} ${weekChar(date)}" else shortDate(date, today)
}

/**
 * 列表行尾与逾期副行共用的待办时间标签格式：
 * 1. 段头已交代的日期不重复，未安排行尾留空；
 * 2. 单点待办按所在分节简洁展示时刻或日期+时刻；
 * 3. 起止时间段完整展示区间（同日 `09:30–11:00`，跨天 `今天 – 明天 11:45`）；
 * 4. 已逾期保留原时刻与区间，方便推迟前判断原计划。
 */
fun formatTaskTimeLabel(
    section: String,
    start: LocalDate?,
    startTime: LocalTime?,
    due: LocalDate?,
    dueTime: LocalTime?,
    now: LocalDateTime,
): String {
    if (section == "未安排" || (start == null && due == null)) return ""
    val today = now.toLocalDate()
    val tomorrow = today.plusDays(1)

    // 只有一端或两端完全相同时归一为单点待办。
    val isSinglePoint = start == null || due == null || (start == due && startTime == dueTime)
    if (isSinglePoint) {
        val date = due ?: start ?: return ""
        val time = if (due != null) dueTime else startTime
        if (section == "已逾期") {
            val day = overdueDayLabel(date, today)
            return if (time != null) "$day $time" else day
        }
        return when {
            date == today || date == tomorrow -> time?.toString().orEmpty()
            !date.isBefore(today) && date.isBefore(today.plusWeeks(2)) ->
                "周${weekChar(date)}${time?.let { " $it" }.orEmpty()}"
            else -> "${shortDate(date, today)}${time?.let { " $it" }.orEmpty()}"
        }
    }

    // 起止时间段（保证展示顺序左早右晚）。
    val sDate: LocalDate
    val sTime: LocalTime?
    val dDate: LocalDate
    val dTime: LocalTime?
    if (start.isAfter(due)) {
        sDate = due; sTime = dueTime; dDate = start; dTime = startTime
    } else {
        sDate = start; sTime = startTime; dDate = due; dTime = dueTime
    }

    if (section == "已逾期") {
        if (sDate == dDate) {
            val day = overdueDayLabel(dDate, today)
            val span = when {
                sTime != null && dTime != null -> "$sTime–$dTime"
                else -> (dTime ?: sTime)?.toString().orEmpty()
            }
            return if (span.isNotEmpty()) "$day $span" else day
        }
        val left = when (sDate) {
            today -> "今天"
            today.minusDays(1) -> "昨天"
            else -> shortDate(sDate, today)
        }
        val rightDay = when (dDate) {
            today -> "今天"
            today.minusDays(1) -> "昨天"
            else -> shortDate(dDate, today)
        }
        val right = if (dTime != null) "$rightDay $dTime" else rightDay
        return "$left – $right"
    }

    // 进行中 · 同日时间段
    if (sDate == dDate) {
        val span = when {
            sTime != null && dTime != null -> "$sTime–$dTime"
            else -> (sTime ?: dTime)?.toString().orEmpty()
        }
        return when {
            dDate == today || dDate == tomorrow -> span
            !dDate.isBefore(today) && dDate.isBefore(today.plusWeeks(2)) ->
                "周${weekChar(dDate)}${if (span.isNotEmpty()) " $span" else ""}"
            else -> "${shortDate(dDate, today)}${if (span.isNotEmpty()) " $span" else ""}"
        }
    }

    // 进行中 · 跨天时间段
    val left = when {
        section == "今天" && sDate == today -> sTime?.toString() ?: "今天"
        section == "明天" && sDate == tomorrow -> sTime?.toString() ?: "明天"
        else -> {
            val day = activeDayLabel(sDate, today)
            if (sTime != null && sDate.isAfter(today)) "$day $sTime" else day
        }
    }
    val rightDay = activeDayLabel(dDate, today)
    val right = if (dTime != null) "$rightDay $dTime" else rightDay
    return "$left – $right"
}
