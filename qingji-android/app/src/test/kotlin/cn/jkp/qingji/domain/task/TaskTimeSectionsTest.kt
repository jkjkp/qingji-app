package cn.jkp.qingji.domain.task

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskTimeSectionsTest {
    private val now = LocalDateTime.parse("2026-12-09T12:00:00")
    private fun section(date: String?, time: String? = null, at: LocalDateTime = now) =
        TaskTimeSections.section(date?.let(LocalDate::parse), time?.let(LocalTime::parse), at)

    @Test fun groupsByTheDocumentedOrder() {
        assertEquals("已逾期", section("2026-12-08"))
        assertEquals("今天", section("2026-12-09"))
        assertEquals("今天", section("2026-12-09", "12:01"))
        assertEquals("明天", section("2026-12-10"))
        assertEquals("本周", section("2026-12-11"))
        assertEquals("下周", section("2026-12-14"))
        assertEquals("更晚", section("2026-12-25"))
        assertEquals("更晚", section("2027-01-04"))
        assertEquals("未安排", section(null))
    }

    @Test fun dateOnlyExpiresNextDayAndTimeExpiresAtDeadline() {
        assertEquals("今天", section("2026-12-09", at = LocalDateTime.parse("2026-12-09T23:59:59")))
        assertEquals("已逾期", section("2026-12-09", at = LocalDateTime.parse("2026-12-10T00:00:00")))
        assertEquals("已逾期", section("2026-12-09", "12:00"))
        assertTrue(TaskTimeSections.isOverdue(LocalDate.parse("2026-12-09"), LocalTime.parse("12:00"), now))
        assertTrue(TaskTimeSections.isOverdue(LocalDate.parse("2026-12-09"), LocalTime.parse("12:00"), LocalDateTime.parse("2026-12-09T12:00")))
        assertFalse(TaskTimeSections.isOverdue(LocalDate.parse("2026-12-09"), null, now))
        assertFalse(TaskTimeSections.isOverdue(null, null, now))
    }

    @Test fun nextWeekTakesPriorityAcrossMonthBoundary() {
        assertEquals("下周", section("2027-01-04", at = LocalDateTime.parse("2026-12-30T12:00:00")))
        assertEquals("明天", section("2027-01-01", at = LocalDateTime.parse("2026-12-31T12:00:00")))
    }

    @Test fun timeSpanStaysInTodayWhileSingleStartExpiresConsistently() {
        fun group(start: String?, time: String?, due: String?, dueTime: String? = null) = TaskTimeSections.section(
            start?.let(LocalDate::parse), time?.let(LocalTime::parse), due?.let(LocalDate::parse), dueTime?.let(LocalTime::parse), now)
        assertEquals("明天", group("2026-12-10", null, null))
        assertEquals("已逾期", group("2026-12-08", null, null))
        assertEquals("已逾期", group("2026-12-09", "09:30", null))
        assertEquals("今天", group("2026-12-09", "18:00", null))
        assertEquals("今天", group("2026-12-09", "18:00", "2026-12-11"))
        assertEquals("明天", group("2026-12-10", "09:00", "2026-12-20"))
        assertEquals("今天", group("2026-12-08", "09:00", "2026-12-20"))
        assertEquals("明天", group("2026-12-14", null, "2026-12-10", "11:00"))
        assertEquals("已逾期", group("2026-12-08", null, "2026-12-09", "11:59"))
        assertEquals("未安排", group(null, null, null))
    }

    @Test fun timedTasksSortBeforeAllDayWithinSameSection() {
        fun key(start: String?, time: String?, due: String?, dueTime: String?) = TaskTimeSections.sortAt(
            start?.let(LocalDate::parse), time?.let(LocalTime::parse), due?.let(LocalDate::parse), dueTime?.let(LocalTime::parse), now)
        assertTrue(key(null, null, "2026-12-09", "14:00") < key(null, null, "2026-12-09", null))
        assertTrue(key("2026-12-09", "09:00", "2026-12-10", "11:45") < key("2026-12-09", null, "2026-12-10", "11:45"))
        assertTrue(key(null, null, "2026-12-10", "09:30") < key(null, null, "2026-12-10", null))
        assertEquals(LocalDateTime.MAX, key(null, null, null, null))
    }
}
