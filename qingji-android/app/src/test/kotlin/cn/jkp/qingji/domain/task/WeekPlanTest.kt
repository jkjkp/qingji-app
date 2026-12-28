package cn.jkp.qingji.domain.task

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class WeekPlanTest {
    private val monday = LocalDate.of(2026, 12, 28)
    private val task = WeekTask(1, "设计", monday, LocalTime.of(9, 15), monday, LocalTime.of(10, 45))

    @Test fun sameDayUsesMinutePrecision() {
        val occurrence = task.occurrences(monday).single()
        assertEquals(90L, occurrence.minutes)
        assertEquals(555, occurrence.entries.single().minute)
        assertEquals(645, occurrence.entries.single().endMinute)
    }

    @Test fun midnightAndYearBoundaryClipWithoutCountingExtraDay() {
        val span = task.copy(startDate = monday.plusDays(3), dueDate = monday.plusWeeks(1), dueTime = LocalTime.MIDNIGHT)
        val occurrence = span.occurrences(monday).single()
        assertEquals(4, occurrence.entries.size)
        assertEquals(4 * 1440L - 555, occurrence.minutes)
        assertEquals(1440, occurrence.entries.last().endMinute)
        assertTrue(span.occurrences(monday.plusWeeks(1)).isEmpty())
    }

    @Test fun crossWeekSplitsAndPreservesCompletion() {
        val span = task.copy(startDate = monday.minusDays(1), dueDate = monday.plusDays(1), done = true)
        assertEquals(1440L - 555, span.occurrences(monday.minusWeeks(1)).single().minutes)
        val occurrence = span.occurrences(monday).single()
        assertEquals(1440L + 645, occurrence.minutes)
        assertEquals(listOf(0, 0), occurrence.entries.map { it.minute })
        assertTrue(occurrence.entries.all { it.done })
    }

    @Test fun noSyntheticTimesForMissingOrReversedEndpoints() {
        val partial = task.copy(startTime = null).occurrences(monday).single()
        assertEquals(0L, partial.minutes)
        assertEquals(listOf(null, 645), partial.entries.map { it.minute })
        assertEquals(0L, task.copy(dueTime = LocalTime.NOON.minusHours(4)).occurrences(monday).single().minutes)
        val free = WeekTask(2, "未安排")
        assertNull(free.occurrences(monday).single().entries.single().day)
        assertNull(free.copy(dueDate = monday).occurrences(monday).single().entries.single().minute)
        assertEquals("开始", task.copy(dueDate = null, dueTime = null).occurrences(monday).single().entries.single().label)
    }

    @Test fun exactSlotCompletionAndNextWeekCarryIn() {
        val rule = RepeatRule(PeriodKind.WEEKLY, monday, times = setOf(LocalTime.of(0, 30), LocalTime.NOON))
        val repeating = task.copy(rule = rule, checked = setOf("$monday 12:00"))
        val week = repeating.occurrences(monday)
        assertEquals(listOf(30L, 90L, 60L), week.map { it.minutes })
        assertEquals(listOf(false, true, false), week.map { it.entries.single().done })
        assertEquals(monday.plusDays(6), week.last().entries.single().day)
        assertEquals(2, repeating.copy(rule = rule.copy(end = monday)).occurrences(monday).size)
    }

    @Test fun dateOnlyRepeatAndQuotaStayOffClock() {
        val rule = RepeatRule(PeriodKind.WEEKLY, monday)
        val dated = task.copy(rule = rule).occurrences(monday).single().entries.single()
        assertNull(dated.minute)
        assertEquals(monday, dated.day)
        assertNull(task.copy(rule = rule.copy(quota = 3)).occurrences(monday).single().entries.single().day)
    }

    @Test fun overlapReusesFreeColumnsAndResetsAfterGroup() {
        fun item(from: Int, to: Int) = WeekEntry(1, "计划", false, monday, from, to)
        val layout = weekColumns(listOf(item(20, 60), item(10, 80), item(60, 70), item(80, 100)))
        assertEquals(listOf(0, 1, 1, 0), layout.map { it.index })
        assertEquals(listOf(2, 2, 2, 1), layout.map { it.count })
    }
}
