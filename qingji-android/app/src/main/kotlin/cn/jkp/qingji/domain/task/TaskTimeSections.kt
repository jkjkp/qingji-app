package cn.jkp.qingji.domain.task

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * 分节名称与判定顺序集中在此配置，增删分节只改这里。
 * 统一「单点时间」与「起止时间段」模型：
 * 1. 单点时间（仅截止或历史仅开始）过点即进「已逾期」；
 * 2. 起止时间段在开始前按开始日归组，进入开始日至截止前归入「今天」，超过截止进「已逾期」；
 * 3. 同分组内带具体时刻的任务排在全天（无时刻）任务之前。
 */
object TaskTimeSections {
    val order = listOf("常规", "今天", "明天", "本周", "下周", "更晚", "未安排")

    /** 单边界逾期判定：只有日期的次日 0 点起算，带时刻的到点即算（含此刻）。 */
    fun isOverdue(dueDate: LocalDate?, dueTime: LocalTime?, now: LocalDateTime): Boolean {
        if (dueDate == null) return false
        return if (dueTime == null) dueDate.isBefore(now.toLocalDate())
        else !dueDate.atTime(dueTime).isAfter(now)
    }

    /** 完整起止逾期判定：有截止看截止，仅填开始的单点记录看开始。 */
    fun isOverdue(
        startDate: LocalDate?,
        startTime: LocalTime?,
        dueDate: LocalDate?,
        dueTime: LocalTime?,
        now: LocalDateTime,
    ): Boolean {
        val effDate = dueDate ?: startDate
        val effTime = if (dueDate != null) dueTime else startTime
        return isOverdue(effDate, effTime, now)
    }

    fun section(dueDate: LocalDate?, dueTime: LocalTime?, now: LocalDateTime): String {
        if (isOverdue(dueDate, dueTime, now)) return "已逾期"
        if (dueDate == null) return "未安排"
        val today = now.toLocalDate()
        if (dueDate == today) return "今天"
        if (dueDate == today.plusDays(1)) return "明天"
        val thisSunday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        if (!dueDate.isAfter(thisSunday)) return "本周"
        if (!dueDate.isAfter(thisSunday.plusWeeks(1))) return "下周"
        return "更晚"
    }

    fun section(startDate: LocalDate?, startTime: LocalTime?, dueDate: LocalDate?, dueTime: LocalTime?, now: LocalDateTime): String {
        if (isOverdue(startDate, startTime, dueDate, dueTime, now)) return "已逾期"
        if (startDate == null && dueDate == null) return "未安排"
        if (dueDate == null) return section(startDate, startTime, now)
        if (startDate == null) return section(dueDate, dueTime, now)
        val effStart = if (startDate.isAfter(dueDate)) dueDate else startDate
        if (!effStart.isAfter(now.toLocalDate())) return "今天"
        return section(effStart, null, now)
    }

    /** 列表内排序键：同日定时事项按时刻升序排前，全天（无时刻）排在当天定时事项之后，未安排沉底。 */
    fun sortAt(startDate: LocalDate?, startTime: LocalTime?, dueDate: LocalDate?, dueTime: LocalTime?, now: LocalDateTime): LocalDateTime {
        val sec = section(startDate, startTime, dueDate, dueTime, now)
        if (sec == "未安排") return LocalDateTime.MAX
        if (sec == "已逾期") {
            val d = (dueDate ?: startDate) ?: return LocalDateTime.MAX
            val t = if (dueDate != null) dueTime else startTime
            return d.atTime(t ?: LocalTime.MAX)
        }
        val today = now.toLocalDate()
        if (sec == "今天") {
            val todayTime = when {
                startDate == today && startTime != null -> startTime
                dueDate == today && dueTime != null -> dueTime
                startDate == null && dueTime != null -> dueTime
                dueDate == null && startTime != null -> startTime
                else -> null
            }
            return today.atTime(todayTime ?: LocalTime.MAX)
        }
        val anchorDate = if (startDate != null && dueDate != null) minOf(startDate, dueDate)
        else (dueDate ?: startDate) ?: return LocalDateTime.MAX
        val anchorTime = when {
            startDate != null && (dueDate == null || !startDate.isAfter(dueDate)) ->
                startTime ?: if (startDate == dueDate) dueTime else null
            else -> dueTime
        }
        return anchorDate.atTime(anchorTime ?: LocalTime.MAX)
    }
}
