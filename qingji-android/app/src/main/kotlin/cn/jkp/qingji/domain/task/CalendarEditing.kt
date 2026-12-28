package cn.jkp.qingji.domain.task

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToLong

enum class DragPart { START, MOVE, END }

data class CalendarDraft(val start: LocalDateTime?, val due: LocalDateTime?) {
    companion object {
        fun create(day: LocalDate, minute: Int): CalendarDraft {
            val start = day.atStartOfDay().plusMinutes((minute / 15).coerceIn(0, 95) * 15L)
            return CalendarDraft(start, start.plusHours(1))
        }
    }

    /** 移动保持原始分钟精度和时长，边缘只能调整真实起止，不能把跨日分割线当作端点。 */
    fun drag(part: DragPart, days: Int, minutes: Float): CalendarDraft {
        val delta = days * 1440L + (minutes / 15).roundToLong() * 15L
        val left = if (part == DragPart.END) start else start?.plusMinutes(delta)
        val right = if (part == DragPart.START) due else due?.plusMinutes(delta)
        if (left != null && right != null && left >= right) return this
        return CalendarDraft(left, right)
    }

    fun overlaps(other: CalendarDraft): Boolean {
        if (start == null || due == null || other.start == null || other.due == null) return false
        return start < due && other.start < other.due && start < other.due && other.start < due
    }
}

fun WeekEntry.dragPart(fraction: Float): DragPart {
    if (minute == null || endMinute == null) return DragPart.MOVE
    val edge = minOf(.25f, 12f / (endMinute - minute))
    return when {
        fraction <= edge && interval?.start?.toLocalDate() == day -> DragPart.START
        fraction >= 1f - edge && interval?.due?.minusNanos(1)?.toLocalDate() == day -> DragPart.END
        else -> DragPart.MOVE
    }
}

/** 只比较精确区间。重复项按截止时刻展开，排除已勾时刻。 */
fun WeekTask.conflictsWith(candidate: CalendarDraft): Boolean {
    val begin = startDate?.atTime(startTime ?: return false) ?: return false
    val finish = dueDate?.atTime(dueTime ?: return false) ?: return false
    if (done || finish <= begin || candidate.start == null || candidate.due == null || candidate.start >= candidate.due) return false
    if (rule == null) return candidate.overlaps(CalendarDraft(begin, finish))
    if (rule.times.isEmpty()) return false
    val duration = Duration.between(begin, finish)
    val limit = candidate.due.plus(duration)
    var day = maxOf(rule.anchor, candidate.start.toLocalDate())
    while (day <= limit.toLocalDate() && (rule.end == null || day <= rule.end)) {
        if (rule.matches(day)) for (time in rule.times) {
            val end = day.atTime(time)
            if (end > candidate.start && end < limit && "$day $time" !in checked) return true
        }
        day = day.plusDays(1)
    }
    return false
}

/** 按日扫描未完成区间。仅边界相接、只有一个时刻及已完成项均不占用时间。 */
fun markCalendarConflicts(entries: List<WeekEntry>): List<WeekEntry> {
    var latest: WeekEntry? = null
    val conflicts = mutableSetOf<WeekEntry>()
    for (item in entries.sortedBy { it.minute }) {
        val start = item.minute ?: continue
        val end = item.endMinute ?: continue
        if (item.done) continue
        val previous = latest
        if (previous != null && start < requireNotNull(previous.endMinute)) {
            conflicts.add(previous)
            conflicts.add(item)
        }
        if (previous == null || end > requireNotNull(previous.endMinute)) latest = item
    }
    return entries.map { if (it in conflicts) it.copy(conflict = true) else it }
}
