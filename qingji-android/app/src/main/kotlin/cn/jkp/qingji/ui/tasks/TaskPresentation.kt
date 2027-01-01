package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.data.task.TaskCompletion
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.quotaCounts
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.TaskTimeSections
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

/** 同一次计算的行、完成记录和分组一起发布，编辑回调不能混用不同批次的数据。 */
internal class TaskPresentation(
    val tasks: List<TaskEntity>,
    val marksById: Map<Long, List<TaskCompletion>>,
    val rows: List<TaskSample>,
    val derived: TasksDerivedState,
    val nextChange: Long,
)

/** 仅在当前页面的后台收集协程内使用。时钟或时区变化时，所有相对日期和排序键一起失效。 */
internal class TaskRowCache {
    val order = TaskOrder()
    private var last: TaskPresentation? = null
    private var previousMarks: List<TaskCompletion>? = null

    fun save(frame: TaskPresentation, marks: List<TaskCompletion>): TaskPresentation {
        last = frame.takeIf { it.rows.size <= 10000 && marks.size <= 10000 }
        previousMarks = if (last != null) marks else null
        return frame
    }

    fun edit(tasks: List<TaskEntity>, marks: List<TaskCompletion>, now: ZonedDateTime): TaskPresentation? {
        val frame = last ?: return null
        if (clock != now || marks != previousMarks || tasks.size != frame.tasks.size) return null
        var index = -1
        for (i in tasks.indices) {
            if (tasks[i] == frame.tasks[i]) continue
            if (index >= 0) return null
            index = i
        }
        if (index < 0) return frame
        val task = tasks[index]
        val old = frame.tasks[index]
        if (task.repeatRule != null ||
            old.copy(title = task.title, note = task.note, updateTime = task.updateTime) != task) return null
        val parsed = parsed(old)?.copy(task = task) ?: return null
        val rows = order.edit(index, parsed)
        remember(parsed, rows.first { it.id == task.id })
        return save(TaskPresentation(tasks, frame.marksById, rows, order.groups(rows), frame.nextChange), marks)
    }

    private var clock: ZonedDateTime? = null
    private val rows = HashMap<Long, Pair<ParsedTask, TaskSample>>()

    fun prepare(tasks: List<TaskEntity>, now: ZonedDateTime) {
        if (clock != now) { rows.clear(); order.reset() }
        clock = now
        if (rows.isNotEmpty()) rows.keys.retainAll(tasks.mapTo(hashSetOf()) { it.id })
    }

    fun parsed(task: TaskEntity) = rows[task.id]?.first?.takeIf { it.task == task }
    fun sample(parsed: ParsedTask) = rows[parsed.task.id]?.takeIf { it.first === parsed }?.second

    fun remember(parsed: ParsedTask, row: TaskSample) {
        // 重复项还依赖完成记录和配额，不能仅凭 TaskEntity 复用。
        val id = parsed.task.id
        if (parsed.task.repeatRule != null) rows.remove(id)
        else if (rows.size < 10000 || id in rows) rows[id] = parsed to row
    }
}

internal fun presentTasks(
    tasks: List<TaskEntity>,
    marks: List<TaskCompletion>,
    now: ZonedDateTime,
    cache: TaskRowCache = TaskRowCache(),
): TaskPresentation {
    cache.edit(tasks, marks, now)?.let { return it }
    cache.prepare(tasks, now)
    val marksById = marks.groupBy { it.taskId }
    val today = now.toLocalDate()
    val zone = now.zone
    val current = now.toInstant().toEpochMilli()
    var nextChange = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    fun consider(date: LocalDateTime) {
        val millis = date.atZone(zone).toInstant().toEpochMilli()
        if (millis > current && millis < nextChange) nextChange = millis
    }
    val rules = tasks.filter { it.repeatRule != null }.associate { it.id to it.repeatRule?.let(RepeatRule::decode) }
    // 配额计数直接复用已订阅的未撤销完成记录，不再对每条配额待办串行查库（消除 N+1 SQL）。
    val counts = quotaCounts(rules, marksById, today, zone)
    val nowLocal = now.toLocalDateTime()
    val ordered = run {
        // 预解析日期与排序键，排序阶段不再重复 LocalDate.parse / LocalTime.parse。
        val parsed = tasks.map { task ->
            val parsed = cache.parsed(task) ?: run {
                val start = task.startDate?.let(LocalDate::parse)
                val startTime = task.startTime?.let(LocalTime::parse)
                val due = task.dueDate?.let(LocalDate::parse)
                val dueTime = task.dueTime?.let(LocalTime::parse)
                ParsedTask(
                    task = task,
                    start = start,
                    startTime = startTime,
                    due = due,
                    dueTime = dueTime,
                    rule = rules[task.id],
                    sortAt = TaskTimeSections.sortAt(start, startTime, due, dueTime, nowLocal),
                )
            }
            if (task.completedTime == null) {
                parsed.start?.atTime(parsed.startTime ?: LocalTime.MIDNIGHT)?.let(::consider)
                parsed.due?.let { date ->
                    consider(if (parsed.dueTime != null) date.atTime(parsed.dueTime) else date.plusDays(1).atStartOfDay())
                }
            }
            parsed
        }
        cache.order.sort(parsed)
    }
    val rows = ordered.map { p ->
        cache.sample(p)?.let { return@map it }
        val task = p.task
        val start = p.start
        val startTime = p.startTime
        val due = p.due
        val dueTime = p.dueTime
        val rule = p.rule
        val taskMarks = marksById[task.id].orEmpty()
        val checked = taskMarks.map { it.slot }.toSet()
        val count = counts[task.id] ?: 0
        val next = if (rule?.quota != null) rule.quotaDate(today, count) else rule?.next(today, checked)
        val beyond = rule?.lunar != null && next == null && rule.end == null
        val repeatTime = when {
            rule == null -> null
            rule.quota != null -> "${rule.period.label} $count/${rule.quota}"
            beyond -> "超出农历表范围"
            next == null -> "已结束"
            rule.lunar != null -> {
                val lunar = cn.jkp.qingji.domain.calendar.LunarCalendar.from(next)
                "农历${lunar?.label.orEmpty()}\n$next"
            }
            else -> "${rule.period.label} · ${next.monthValue}/${next.dayOfMonth}"
        }
        val ended = rule != null && next == null && !beyond
        val slots = if (rule == null) emptyList() else rule.slots(today).ifEmpty { next?.let(rule::slots).orEmpty() }
        val section = if (rule != null) "常规" else TaskTimeSections.section(start, startTime, due, dueTime, nowLocal)
        // 行尾用简洁时刻（原型 todo-final），详情面板保留完整起止描述。
        val time = if (task.completedTime != null) {
            val finished = Instant.ofEpochMilli(task.completedTime).atZone(zone).toLocalDate()
            when {
                finished == today -> "今天完成"
                finished == today.minusDays(1) -> "昨天完成"
                finished.year == today.year -> "${finished.monthValue}/${finished.dayOfMonth} 完成"
                else -> "${finished.year}/${finished.monthValue}/${finished.dayOfMonth} 完成"
            }
        } else {
            taskTimeLabel(section, start, startTime, due, dueTime, nowLocal)
        }
        val fullTime = listOfNotNull(
            task.startDate?.let { "开始 $it${task.startTime?.let { time -> " · $time" }.orEmpty()}" },
            task.dueDate?.let { "截止 $it${task.dueTime?.let { time -> " · $time" }.orEmpty()}" },
        ).joinToString("  ")
        TaskSample(id = task.id, title = task.title, section = section,
            time = repeatTime ?: time,
            fullTime = fullTime, repeat = rule?.label.orEmpty(), slots = slots, checkedSlots = checked.intersect(slots.toSet()),
            schedule = cn.jkp.qingji.domain.task.TaskSchedule(start, startTime, due, dueTime),
            startReminder = task.startReminder, dueReminder = task.dueReminder,
            reminderPlan = task.reminderPlan,
            note = task.note.orEmpty(), done = task.completedTime != null || ended,
            completedTime = if (ended) taskMarks.maxOfOrNull { it.completedAt } else task.completedTime)
            .also { cache.remember(p, it) }
    }
    return cache.save(TaskPresentation(tasks, marksById, rows, cache.order.groups(rows), nextChange), marks)
}
