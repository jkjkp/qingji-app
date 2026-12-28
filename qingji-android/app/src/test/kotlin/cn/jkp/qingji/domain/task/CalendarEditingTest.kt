package cn.jkp.qingji.domain.task

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class CalendarEditingTest {
    private val day = LocalDate.of(2026, 12, 31)
    private val task = WeekTask(1, "设计", day, LocalTime.of(9, 0), day, LocalTime.of(10, 0))
    private val draft = CalendarDraft.create(day, 548)

    @Test fun longPressSnapsAndMayEndTomorrow() {
        assertEquals(day.atTime(9, 0), draft.start)
        assertEquals(day.atTime(10, 0), draft.due)
        assertEquals(day.plusDays(1).atTime(0, 45), CalendarDraft.create(day, 1439).due)
    }

    @Test fun movePreservesDurationAndResizeRejectsInversion() {
        val moved = draft.drag(DragPart.MOVE, 1, -16f)
        assertEquals(day.plusDays(1).atTime(8, 45), moved.start)
        assertEquals(day.plusDays(1).atTime(9, 45), moved.due)
        assertEquals(draft, draft.drag(DragPart.END, 0, -60f))
        assertEquals(day.atTime(9, 15), draft.drag(DragPart.START, 0, 12f).start)
    }

    @Test fun onlyRealEdgesResize() {
        val split = task.copy(dueDate = day.plusDays(1)).occurrences(day).single().entries
        assertEquals(DragPart.START, split.first().dragPart(.001f))
        assertEquals(DragPart.MOVE, split.first().dragPart(.999f))
        assertEquals(DragPart.MOVE, split.last().dragPart(0f))
        assertEquals(DragPart.END, split.last().dragPart(1f))
    }

    @Test fun touchingIntervalsAndCompletedTasksDoNotConflict() {
        assertTrue(task.conflictsWith(draft))
        assertFalse(task.conflictsWith(draft.drag(DragPart.MOVE, 0, 60f)))
        assertFalse(task.copy(done = true).conflictsWith(draft))
        assertFalse(task.copy(startTime = null).conflictsWith(draft))
    }

    @Test fun repeatedOverlapCanStartOnPreviousDayAndSkipMarkedSlots() {
        val next = day.plusDays(1)
        val repeating = task.copy(rule = RepeatRule(PeriodKind.DAILY, next, times = setOf(LocalTime.of(0, 30))))
        val late = CalendarDraft.create(day, 1410)
        assertTrue(repeating.conflictsWith(late))
        assertFalse(repeating.copy(checked = setOf("$next 00:30")).conflictsWith(late))
    }

    @Test fun calendarFlagsOnlyConcurrentActiveIntervals() {
        val item = WeekEntry(1, "计划", false, day, 540, 600)
        val result = markCalendarConflicts(listOf(item, item.copy(id = 2, minute = 580),
            item.copy(id = 3, done = true), item.copy(id = 4, minute = 600, endMinute = 630)))
        assertEquals(listOf(true, true, false, false), result.map { it.conflict })
    }

    @Test fun dayAndMonthClipToActualCalendarBoundaries() {
        val span = task.copy(dueDate = day.plusDays(1))
        assertEquals(900L, span.occurrences(day, 1).single().minutes)
        assertEquals(600L, span.occurrences(day.plusDays(1), 31).single().minutes)
    }
}
