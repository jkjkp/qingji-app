package cn.jkp.qingji.data.task

import androidx.sqlite.db.SimpleSQLiteQuery
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.WeekEntry
import cn.jkp.qingji.domain.task.WeekTask
import cn.jkp.qingji.domain.task.occurrences
import cn.jkp.qingji.domain.task.CalendarDraft
import cn.jkp.qingji.domain.task.conflictsWith
import cn.jkp.qingji.domain.task.markCalendarConflicts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate
import java.time.LocalTime

data class WeekSummary(val total: Int, val completed: Int, val minutes: Long)
data class TaskWeek(val days: Map<LocalDate?, List<WeekEntry>>, val summary: WeekSummary)

internal suspend fun TaskDao.buildCalendar(
    first: LocalDate, dayCount: Int,
    types: List<TaskType>,
    tasks: List<TaskEntity>,
    marks: Map<Long, List<TaskCompletion>>,
): TaskWeek {
    val byId = types.associateBy { it.id }
    val occurrences = tasks.flatMap { row ->
        val type = byId[row.typeId]
        row.asWeekTask(marks[row.id].orEmpty()).occurrences(first, dayCount).map { plan ->
            plan.copy(entries = plan.entries.map {
                it.copy(typeName = type?.name, rgb = type?.rgb, tentative = row.tentative, repeating = row.repeatRule != null)
            })
        }
    }
    val scheduled = occurrences.filter { it.entries.first().day != null }
    // 重复计划按周动态展开，未落库。仅用内部整数生成临时行，避免绑定参数上限和逐条查库。
    val summary = if (scheduled.isEmpty()) WeekSummary(0, 0, 0) else {
        val values = scheduled.joinToString(",") { "(${if (it.entries.first().done) 1 else 0},${it.minutes})" }
        weekSummary(SimpleSQLiteQuery(
            "WITH plan(done, duration) AS (VALUES $values) " +
                "SELECT count(*) AS total, sum(done) AS completed, sum(duration) AS minutes FROM plan"
        ))
    }
    val days = occurrences.flatMap { it.entries }.groupBy { it.day }.mapValues { (_, items) ->
        markCalendarConflicts(items.sortedBy { it.minute })
    }
    return TaskWeek(days, summary)
}

internal fun TaskEntity.asWeekTask(marks: List<TaskCompletion>) = WeekTask(
    id, title, startDate?.let(LocalDate::parse), startTime?.let(LocalTime::parse),
    dueDate?.let(LocalDate::parse), dueTime?.let(LocalTime::parse), completedTime != null,
    repeatRule?.let(RepeatRule::decode), marks.mapTo(mutableSetOf()) { it.slot },
)

/** 编辑时仅提示冲突，允许保存。重复草稿从下一计划日起预检 31 天。 */
internal fun TaskRepository.calendarConflicts(
    id: Long?, draft: CalendarDraft, rule: RepeatRule?, today: LocalDate,
) = combine(observeTasks(), completions()) { rows, marks ->
    val byTask = marks.groupBy { it.taskId }
    val others = rows.filter { it.id != id && it.completedTime == null }.map { it.asWeekTask(byTask[it.id].orEmpty()) }
    val intervals = if (rule == null) listOf(draft) else {
        val checked = byTask[id].orEmpty().mapTo(mutableSetOf()) { it.slot }
        val first = rule.next(today, checked) ?: return@combine emptyList<String>()
        WeekTask(0, "", draft.start?.toLocalDate(), draft.start?.toLocalTime(),
            draft.due?.toLocalDate(), draft.due?.toLocalTime(), rule = rule, checked = checked)
            .occurrences(first, 31).filterNot { it.entries.first().done }.mapNotNull { it.entries.first().interval }
    }
    others.asSequence().filter { task -> intervals.any { task.conflictsWith(it) } }.map { it.title }.take(3).toList()
}.flowOn(Dispatchers.Default)
