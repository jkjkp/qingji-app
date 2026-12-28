package cn.jkp.qingji.domain.search

import cn.jkp.qingji.domain.task.TaskTimeSections
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 缺日期和在未来到期都不可能逾期。今天同时允许已逾期和进行中。 */
fun SearchFilters.taskConflict(now: Long, zone: ZoneId): String? {
    if (noDeadline && todoStatus == TodoStatus.OVERDUE) return "没有截止日期的待办不会逾期"
    val dates = time?.window(now, zone) ?: return null
    return when {
        todoStatus == TodoStatus.OVERDUE && dates.startMs > now -> "未来到期的待办还没有逾期"
        todoStatus == TodoStatus.IN_PROGRESS && dates.endMs <= now -> "截止日期已过的待办不属于进行中"
        else -> null
    }
}

private val shortDate = DateTimeFormatter.ofPattern("M月d日")
private val fullDate = DateTimeFormatter.ofPattern("yyyy年M月d日")

data class TaskSearchMeta(val status: TodoStatus, val deadline: String)

fun SearchItem.taskMeta(now: LocalDateTime): TaskSearchMeta {
    val due = dueDate?.let(LocalDate::parse)
    val status = when {
        completed -> TodoStatus.DONE
        TaskTimeSections.isOverdue(due, dueTime?.let(LocalTime::parse), now) -> TodoStatus.OVERDUE
        else -> TodoStatus.IN_PROGRESS
    }
    val today = now.toLocalDate()
    val day = when (due) {
        null -> "无截止日期"
        today -> "今天"
        today.minusDays(1) -> "昨天"
        today.plusDays(1) -> "明天"
        else -> due.format(if (due.year == today.year) shortDate else fullDate)
    }
    return TaskSearchMeta(status, if (due != null && dueTime != null) "$day $dueTime" else day)
}

/** 在窄屏也能在前两行看见命中词。去掉多行文本的换行但保持原高亮下标。 */
fun SearchText.taskPreview(): SearchText {
    val first = highlights.firstOrNull()?.first ?: 0
    // 短句能直接容纳时，保留开头的语境。
    var start = if (text.length <= SearchSnippets.SHORT_PREVIEW_LENGTH) 0 else (first - 6).coerceAtLeast(0)
    if (start > 0 && text[start].isLowSurrogate()) start--
    val prefix = if (start > 0) "…" else ""
    val shift = start - prefix.length
    return SearchText(
        prefix + text.substring(start).replace('\n', ' ').replace('\r', ' '),
        highlights.map { it.first - shift..it.last - shift },
    )
}
