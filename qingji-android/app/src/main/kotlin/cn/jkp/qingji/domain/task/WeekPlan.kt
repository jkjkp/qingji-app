package cn.jkp.qingji.domain.task

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

data class WeekTask(
    val id: Long,
    val title: String,
    val startDate: LocalDate? = null,
    val startTime: LocalTime? = null,
    val dueDate: LocalDate? = null,
    val dueTime: LocalTime? = null,
    val done: Boolean = false,
    val rule: RepeatRule? = null,
    val checked: Set<String> = emptySet(),
)

data class WeekEntry(
    val id: Long,
    val title: String,
    val done: Boolean,
    val day: LocalDate?,
    val minute: Int? = null,
    val endMinute: Int? = null,
    val label: String = "",
    val typeName: String? = null,
    val rgb: Int? = null,
    val tentative: Boolean = false,
    val repeating: Boolean = false,
    val conflict: Boolean = false,
    val interval: CalendarDraft? = null,
)

data class WeekOccurrence(val entries: List<WeekEntry>, val minutes: Long)

private fun LocalTime.minuteOfDay() = toSecondOfDay() / 60

/** 每次计划在所选范围只计一项。先按当地时间裁到日历窗口，再按午夜分段。 */
fun WeekTask.occurrences(first: LocalDate, dayCount: Int = 7): List<WeekOccurrence> = buildList {
    val until = first.plusDays(dayCount.toLong())
    val from = first.atStartOfDay()
    val to = until.atStartOfDay()
    val start = startTime?.let { startDate?.atTime(it) }
    val due = dueTime?.let { dueDate?.atTime(it) }
    val duration = if (start != null && due != null && due > start) Duration.between(start, due) else null

    fun interval(begin: LocalDateTime, finish: LocalDateTime, completed: Boolean) {
        val left = maxOf(begin, from)
        val right = minOf(finish, to)
        if (left >= right) return
        val parts = buildList {
            var cursor = left
            while (cursor < right) {
                val day = cursor.toLocalDate()
                val midnight = day.plusDays(1).atStartOfDay()
                val endMinute = if (right >= midnight) 1440 else right.toLocalTime().minuteOfDay()
                add(WeekEntry(id, title, completed, day, cursor.toLocalTime().minuteOfDay(), endMinute, interval = CalendarDraft(begin, finish)))
                cursor = midnight
            }
        }
        add(WeekOccurrence(parts, Duration.between(left, right).toMinutes()))
    }

    fun flexible(label: String) {
        add(WeekOccurrence(listOf(WeekEntry(id, title, done, null, label = label)), 0))
    }

    when {
        rule?.quota != null -> {
            if (rule.anchor < until && (rule.end == null || rule.end >= first)) {
                flexible("${rule.period.label} ${rule.quota} 次")
            }
        }
        rule != null -> {
            // 截止时刻可能落在下周，开始仍在本周。仅展开与可见窗口相交的日期。
            var day = maxOf(first, rule.anchor)
            val last = minOf(to.plus(duration ?: Duration.ZERO).minusNanos(1).toLocalDate(), rule.end ?: LocalDate.MAX)
            while (day <= last) {
                for (slot in rule.slots(day)) {
                    val time = slot.substringAfter(' ', "").takeIf { it.isNotEmpty() }?.let(LocalTime::parse)
                    if (time != null && duration != null) {
                        val finish = day.atTime(time)
                        interval(finish.minus(duration), finish, slot in checked)
                    } else if (day < until) {
                        val entry = WeekEntry(id, title, slot in checked, day, time?.minuteOfDay(), label = if (time == null) "" else "截止")
                        add(WeekOccurrence(listOf(entry), 0))
                    }
                }
                day = day.plusDays(1)
            }
        }
        duration != null -> interval(requireNotNull(start), requireNotNull(due), done)
        startDate == null && dueDate == null -> flexible("")
        else -> {
            val entries = buildList {
                fun point(day: LocalDate?, time: LocalTime?, label: String) {
                    if (day != null && day >= first && day < until) {
                        add(WeekEntry(id, title, done, day, time?.minuteOfDay(), label = label,
                            interval = time?.let { CalendarDraft(start, due) }))
                    }
                }
                if (startDate == dueDate && startTime == dueTime) point(startDate, startTime, "")
                else {
                    point(startDate, startTime, "开始")
                    point(dueDate, dueTime, "截止")
                }
            }
            if (entries.isNotEmpty()) add(WeekOccurrence(entries, 0))
        }
    }
}

data class WeekColumn(val entry: WeekEntry, val index: Int, val count: Int)

/** 同一组相交时间块共用列宽，结束与下一项开始相同时可复用原列。 */
fun weekColumns(entries: List<WeekEntry>): List<WeekColumn> = buildList {
    val ends = mutableListOf<Int>()
    val group = mutableListOf<Pair<WeekEntry, Int>>()
    fun flush() {
        for ((entry, index) in group) add(WeekColumn(entry, index, ends.size))
        group.clear()
        ends.clear()
    }
    for (entry in entries.filter { it.minute != null }.sortedBy { it.minute }) {
        val start = requireNotNull(entry.minute)
        if (ends.all { it <= start }) flush()
        val index = ends.indexOfFirst { it <= start }.let { if (it < 0) ends.size else it }
        val end = entry.endMinute ?: (start + 20)
        if (index == ends.size) ends.add(end) else ends[index] = end
        group.add(entry to index)
    }
    flush()
}
