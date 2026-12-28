package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.data.task.TaskCompletion
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.task.PeriodKind
import cn.jkp.qingji.domain.task.RepeatRule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZonedDateTime

class TaskPresentationTest {
    private val now = ZonedDateTime.parse("2026-12-17T08:00:00+08:00[Asia/Shanghai]")
    private val task = TaskEntity(id = 1, title = "出门", createTime = 1, updateTime = 1,
        startDate = "2026-12-17", startTime = "09:00", dueDate = "2026-12-17", dueTime = "10:00")

    @Test fun startDeadlineAndMidnightRemainSeparateRefreshBoundaries() {
        for (hour in listOf(0L, 1L, 2L)) {
            val presentation = presentTasks(listOf(task), emptyList(), now.plusHours(hour))
            val next = if (hour == 2L) 16L else hour + 1
            assertEquals(now.plusHours(next).toInstant().toEpochMilli(), presentation.nextChange)
            assertEquals(deriveTasksState(presentation.rows, "", "日"), presentation.derived)
        }
    }

    @Test fun editingOneTaskReusesTheRestUntilTheClockChanges() {
        val cache = TaskRowCache()
        val other = task.copy(id = 2, completedTime = 1)
        val initial = presentTasks(listOf(task, other), emptyList(), now, cache)
        val changed = listOf(task.copy(title = "新标题"), other)
        val edited = presentTasks(changed, emptyList(), now, cache)
        assertEquals("新标题", edited.rows.first().title)
        org.junit.Assert.assertSame(initial.rows.last(), edited.rows.last())
        val later = presentTasks(changed, emptyList(), now.plusHours(3), cache)
        assertEquals("已逾期", later.rows.first().section)
        assertEquals(presentTasks(changed, emptyList(), now.plusHours(3)).rows, later.rows)
        assertEquals(1, presentTasks(listOf(task), emptyList(), now, cache).rows.size)
    }

    @Test fun marksAndUndoAreVisibleWithoutChangingTheTaskOrClock() {
        val cache = TaskRowCache()
        val day = now.toLocalDate()
        val rule = RepeatRule(PeriodKind.DAILY, day, end = day)
        val series = listOf(task.copy(repeatRule = rule.encode()))
        val mark = TaskCompletion(task.id, rule.slots(day).single(), rule.encode(), 1)
        assertEquals(false, presentTasks(series, emptyList(), now, cache).rows.single().done)
        assertEquals(true, presentTasks(series, listOf(mark), now, cache).rows.single().done)
        assertEquals(false, presentTasks(series, emptyList(), now, cache).rows.single().done)
    }

    @Test fun timeMovesCompletionAndTiesMatchFullCalculation() {
        val cache = TaskRowCache()
        val other = task.copy(id = 2, dueTime = "12:00")
        val third = task.copy(id = 3, completedTime = 1)
        val late = task.copy(startDate = "2026-12-24", dueDate = "2026-12-24")
        val inputs = listOf(
            listOf(task, other, third),
            listOf(other, third, late),
            listOf(other, third, late.copy(title = "下午")),
            listOf(other, third, late.copy(completedTime = 2)),
            listOf(other, task, third),
            listOf(other, task.copy(title = "上午"), third),
            listOf(third, other),
        )
        for (tasks in inputs) {
            val result = presentTasks(tasks, emptyList(), now, cache)
            val reference = presentTasks(tasks, emptyList(), now)
            assertEquals(reference.rows, result.rows)
            assertEquals(reference.derived, result.derived)
            assertEquals(reference.nextChange, result.nextChange)
        }
    }

    @Test fun randomizedEditsStayEquivalentToFreshFrames() {
        val random = kotlin.random.Random(17)
        val cache = TaskRowCache()
        val tasks = (1L..60L).map { task.copy(id = it, createTime = it % 4) }.toMutableList()
        repeat(200) { step ->
            val i = random.nextInt(tasks.size)
            val current = tasks[i]
            tasks[i] = when (random.nextInt(5)) {
                0 -> current.copy(completedTime = if (current.completedTime == null) 1L else null)
                1 -> current.copy(title = "修改$step")
                2 -> current.copy(startDate = null, startTime = null, dueDate = "2026-12-" + random.nextInt(15, 31))
                3 -> current.copy(note = "备注$step")
                else -> current.copy(dueTime = listOf("09:10", "13:30", "21:20").random(random))
            }
            val input = tasks.sortedWith(compareBy({ it.dueDate }, { it.dueTime }, { it.createTime }))
            val clock = now.plusHours((step / 30).toLong())
            val incremental = presentTasks(input, emptyList(), clock, cache)
            val reference = presentTasks(input, emptyList(), clock)
            assertEquals("step $step", reference.rows, incremental.rows)
            assertEquals("step $step", reference.derived, incremental.derived)
            assertEquals("step $step", reference.nextChange, incremental.nextChange)
        }
    }

    @Test fun completedTabUsesActualMillisecondsAcrossEditsAndRecompletion() {
        val cache = TaskRowCache()
        val time = now.toInstant().toEpochMilli()
        val older = task.copy(completedTime = time - 1)
        val newer = task.copy(id = 2, createTime = 2, startDate = null, startTime = null,
            dueDate = null, dueTime = null, completedTime = time)
        fun order(first: TaskEntity) = presentTasks(listOf(first, newer), emptyList(), now, cache)
            .derived.doneRows.map { it.id }

        assertEquals(listOf(2L, 1L), order(older))
        assertEquals(listOf(2L, 1L), order(older.copy(title = "改名", updateTime = time + 1)))
        assertEquals(listOf(1L, 2L), order(task.copy(completedTime = time)))
        assertEquals(listOf(2L), order(task))
        assertEquals(listOf(1L, 2L), order(task.copy(completedTime = time + 2)))
    }

    @Test fun endedSeriesUsesLatestMarkAndUnmarkedSeriesComesLast() {
        val cache = TaskRowCache()
        val day = now.toLocalDate()
        val yesterday = day.minusDays(1)
        val firstDay = yesterday.minusDays(1)
        val rule = RepeatRule(PeriodKind.DAILY, firstDay, end = yesterday).encode()
        val ended = task.copy(repeatRule = rule)
        val tasks = listOf(ended, ended.copy(id = 2), task.copy(id = 3, completedTime = 20))
        val mark = TaskCompletion(2, yesterday.toString(), rule, 10)
        fun order(marks: List<TaskCompletion>) = presentTasks(tasks, marks, now, cache)
            .derived.doneRows.map { it.id }

        assertEquals(listOf(3L, 2L, 1L), order(listOf(mark)))
        assertEquals(listOf(2L, 3L, 1L), order(listOf(mark.copy(completedAt = 30))))
        val lateCheck = TaskCompletion(2, firstDay.toString(), rule, 30)
        assertEquals(listOf(2L, 3L, 1L), order(listOf(lateCheck, mark)))
        assertEquals(listOf(3L, 2L, 1L), order(listOf(mark)))
    }

    @Test fun completedTasksDoNotScheduleAnotherDeadline() {
        val presentation = presentTasks(listOf(task.copy(completedTime = 1)), emptyList(), now)
        assertEquals(now.plusHours(16).toInstant().toEpochMilli(), presentation.nextChange)
        assertEquals("出门", presentation.derived.doneRows.single().title)
    }
}
