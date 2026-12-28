package cn.jkp.qingji.domain.task

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskScheduleTest {
    private val now = LocalDateTime.parse("2026-12-19T19:38")
    private val monday = LocalDate.parse("2026-12-21")
    private val old = TaskSchedule.parse("2026-12-16", "23:30", "2026-12-18", "00:15")

    @Test fun movingExactTimeKeepsMinutesAcrossYear() {
        assertEquals(
            TaskSchedule.parse("2026-12-31", "09:00", "2027-01-01", "09:45"),
            old.postponed(LocalDate.parse("2026-12-31"), LocalTime.of(9, 0), false, now),
        )
    }

    @Test fun movingOnlyDeadlineAutoAlignsStartWhenEarlierThanStart() {
        assertEquals(old.copy(dueDate = monday), old.postponed(monday, null, true, now))
        assertEquals(old.copy(dueDate = monday, dueTime = null), old.postponed(monday, null, true, now, clearTime = true))
        val futureStart = old.copy(startDate = monday.plusDays(2))
        assertEquals(
            TaskSchedule(monday, LocalTime.of(0, 15), monday, LocalTime.of(0, 15)),
            futureStart.postponed(monday, null, true, now),
        )
    }

    @Test fun mixedPrecisionKeepsCalendarSpanAndDoesNotInventTime() {
        val move = old.copy(startTime = null).postponed(monday, null, false, now)
        assertEquals(TaskSchedule.parse("2026-12-21", null, "2026-12-23", "00:15"), move)
        assertEquals("下周", TaskTimeSections.section(move.startDate, move.startTime, move.dueDate, move.dueTime, now))
    }

    @Test fun todayExpiredSlotPreservesOriginalTimeAndAllowsExplicitPastTime() {
        val today = now.toLocalDate()
        val past = TaskSchedule.parse("2026-12-18", "06:00", "2026-12-18", "09:00")
        assertEquals(TaskSchedule.parse("2026-12-19", "06:00", "2026-12-19", "09:00"), past.postponed(today, null, false, now))
        assertEquals(TaskSchedule.parse("2026-12-19", "12:00", "2026-12-19", "15:00"), past.postponed(today, LocalTime.NOON, false, now))
        assertEquals(TaskSchedule(today, null, today, null), past.postponed(today, null, false, now, clearTime = true))
    }

    @Test fun smartLinkageShiftsEndWhenStartMovesLaterAndKeepsStartAnchorOnPostpone() {
        val block = TaskSchedule.parse("2026-12-26", "09:00", "2026-12-26", "10:30")
        assertEquals(
            TaskSchedule.parse("2026-12-26", "14:00", "2026-12-26", "15:30"),
            block.withStartChanged(LocalDate.parse("2026-12-26"), LocalTime.of(14, 0)),
        )
        assertEquals(
            TaskSchedule.parse("2026-12-25", "08:00", "2026-12-25", "08:00"),
            block.withDueChanged(LocalDate.parse("2026-12-25"), LocalTime.of(8, 0)),
        )
        val onlyStart = TaskSchedule.parse("2026-12-18", "18:00", null, null)
        assertEquals(
            TaskSchedule.parse("2026-12-19", "18:00", null, null),
            onlyStart.postponed(now.toLocalDate(), null, false, now),
        )
    }
}
