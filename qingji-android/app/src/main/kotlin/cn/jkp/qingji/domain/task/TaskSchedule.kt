package cn.jkp.qingji.domain.task

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * 待办时间安排模型：统一支持「未安排」「单点时间」与「起止时间段」，
 * 并通过起止智能联动保证时间段不倒挂，无需弹错阻断用户。
 */
data class TaskSchedule(
    val startDate: LocalDate?, val startTime: LocalTime?,
    val dueDate: LocalDate?, val dueTime: LocalTime?,
) {
    val spansDays get() = startDate != null && dueDate != null && startDate < dueDate
    val isRange get() = startDate != null && dueDate != null && (startDate != dueDate || startTime != dueTime)

    /** 修改开始时间时智能联动：若新开始晚于原截止，按原跨度自动将截止顺延。 */
    fun withStartChanged(newStartDate: LocalDate?, newStartTime: LocalTime?): TaskSchedule {
        if (newStartDate == null) return copy(startDate = null, startTime = null)
        if (dueDate == null) return TaskSchedule(newStartDate, newStartTime, null, null)
        if (startDate != null && startTime != null && dueTime != null && newStartTime != null) {
            val oldStartAt = startDate.atTime(startTime)
            val oldDueAt = dueDate.atTime(dueTime)
            val newStartAt = newStartDate.atTime(newStartTime)
            if (newStartAt.isAfter(oldDueAt)) {
                val duration = Duration.between(oldStartAt, oldDueAt).coerceAtLeast(Duration.ZERO)
                val shifted = newStartAt.plus(duration)
                return TaskSchedule(newStartDate, newStartTime, shifted.toLocalDate(), shifted.toLocalTime())
            }
        }
        if (newStartDate.isAfter(dueDate)) {
            val spanDays = if (startDate != null) ChronoUnit.DAYS.between(startDate, dueDate).coerceAtLeast(0) else 0L
            val shiftedDue = newStartDate.plusDays(spanDays)
            val shiftedTime = if (spanDays == 0L && newStartTime != null && dueTime != null && newStartTime.isAfter(dueTime))
                newStartTime else dueTime
            return TaskSchedule(newStartDate, newStartTime, shiftedDue, shiftedTime)
        }
        if (newStartDate == dueDate && newStartTime != null && dueTime != null && newStartTime.isAfter(dueTime)) {
            return TaskSchedule(newStartDate, newStartTime, dueDate, newStartTime)
        }
        return copy(startDate = newStartDate, startTime = newStartTime)
    }

    /** 修改截止时间时智能联动：若新截止早于原开始，自动将开始前移对齐，零报错拦截。 */
    fun withDueChanged(newDueDate: LocalDate?, newDueTime: LocalTime?): TaskSchedule {
        if (newDueDate == null) return copy(dueDate = null, dueTime = null)
        if (startDate == null) return TaskSchedule(null, null, newDueDate, newDueTime)
        if (newDueDate.isBefore(startDate)) {
            val alignedTime = when {
                newDueTime != null && startTime != null -> newDueTime
                newDueTime != null -> null
                else -> startTime
            }
            return TaskSchedule(newDueDate, alignedTime, newDueDate, newDueTime)
        }
        if (newDueDate == startDate && startTime != null && newDueTime != null && newDueTime.isBefore(startTime)) {
            return TaskSchedule(startDate, newDueTime, newDueDate, newDueTime)
        }
        return copy(dueDate = newDueDate, dueTime = newDueTime)
    }

    fun movedTo(
        date: LocalDate,
        time: LocalTime? = null,
        deadlineOnly: Boolean = false,
        clearTime: Boolean = false,
    ): TaskSchedule {
        // 保留原时间的角色，否则“开始前”提醒在改期后会失去锚点。
        if (dueDate == null && startDate != null && !deadlineOnly) {
            val resolved = when {
                clearTime -> null
                time != null -> time
                else -> startTime
            }
            return TaskSchedule(date, resolved, null, null)
        }
        val resolvedDueTime = when {
            clearTime -> null
            time != null -> time
            else -> dueTime
        }
        if (deadlineOnly) return withDueChanged(date, resolvedDueTime)
        if (startDate == null) return copy(dueDate = date, dueTime = resolvedDueTime)
        if (dueDate != null && dueDate < startDate) return withDueChanged(date, resolvedDueTime)
        val end = dueDate?.plusDays(ChronoUnit.DAYS.between(startDate, date))
        if (clearTime) return TaskSchedule(date, null, end, null)
        if (time != null && startTime != null && dueDate != null && dueTime != null) {
            val startAt = startDate.atTime(startTime)
            val dueAt = dueDate.atTime(dueTime)
            if (!dueAt.isBefore(startAt)) {
                val duration = Duration.between(startAt, dueAt)
                val newEnd = date.atTime(time).plus(duration)
                return TaskSchedule(date, time, newEnd.toLocalDate(), newEnd.toLocalTime())
            }
        }
        return TaskSchedule(date, time ?: startTime, end, dueTime)
    }

    /** 按原计划顺延并继承原时刻；起止冲突自动联动，不抛错阻断用户。 */
    fun postponed(
        date: LocalDate,
        time: LocalTime?,
        deadlineOnly: Boolean,
        @Suppress("UNUSED_PARAMETER") now: LocalDateTime,
        clearTime: Boolean = false,
    ): TaskSchedule = movedTo(date, time, deadlineOnly, clearTime)

    companion object {
        fun parse(start: String?, from: String?, due: String?, until: String?) = TaskSchedule(
            start?.takeIf(String::isNotBlank)?.let(LocalDate::parse), from?.takeIf(String::isNotBlank)?.let(LocalTime::parse),
            due?.takeIf(String::isNotBlank)?.let(LocalDate::parse), until?.takeIf(String::isNotBlank)?.let(LocalTime::parse),
        )
    }
}
