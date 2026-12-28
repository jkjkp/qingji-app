package cn.jkp.qingji.domain.task

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class ReminderSuggestionsTest {
    private val fixed = ReminderSpec("fixed", at = "2027-04-03T18:00")
    private val custom = ReminderPlan(listOf(ReminderSpec("start", -20), ReminderSpec("due", -60)), 15, 4)

    @Test fun recommendationsUseTitleAndFrequentRelativeTimesOnly() {
        val plan = ReminderPlan(listOf(fixed, ReminderSpec("due", -20, strength = "strong"),
            ReminderSpec("start", -15)), 30, 3)
        val history = listOf(plan, plan, custom)
        assertEquals(listOf(ReminderSpec("start", -15), ReminderSpec("due", -20)),
            reminderSuggestions("明天开会", true, true, history))
        assertEquals(listOf(ReminderSpec("due", -1440), ReminderSpec("due", -20)),
            reminderSuggestions("续费", false, true, history))
        assertTrue(reminderSuggestions("续费", false, false, history).isEmpty())
        assertTrue(reminderSuggestions("无明确场景", true, true, listOf(plan)).isEmpty())
    }

    @Test fun commonSuggestionsAvoidPrivateFixedDatesAndLimitTheList() {
        val plan = ReminderPlan((1..10).map { ReminderSpec("due", -it) } + fixed)
        val result = reminderSuggestions("高铁", false, true, listOf(plan, plan))
        assertEquals(listOf(-120, -1, -2), result.map { it.minutes })
        assertTrue(result.all { it.anchor == "due" && it.at.isEmpty() })
    }

    @Test fun unscheduledItemsOfferFutureClockTimesOnlyAfterRepeatedUse() {
        val now = LocalDateTime.parse("2030-06-05T18:00")
        val late = fixed.copy(at = "2027-04-03T20:15", strength = "strong")
        val plan = ReminderPlan(listOf(fixed, late, late.copy(at = "2027-04-04T20:15")))
        assertTrue(commonFixedReminders(listOf(plan), now).isEmpty())
        assertEquals(listOf(ReminderSpec("fixed", at = "2030-06-06T18:00"),
            ReminderSpec("fixed", at = "2030-06-05T20:15")),
            commonFixedReminders(listOf(plan, plan), now))
    }

    @Test fun defaultRulesAreFilteredByAvailableTimeAndExplicitChoicesWin() {
        assertEquals(custom.forSchedule(false, true),
            reminderPlanForEditor(null, false, false, false, true, custom, null))
        assertEquals(custom, reminderPlanForEditor(null, false, false, true, true, custom, null))
        assertEquals(ReminderPlan(), reminderPlanForEditor(null, false, false, true, true, custom, ReminderPlan()))
        val onlyFixed = ReminderPlan(listOf(fixed))
        assertEquals(onlyFixed, reminderPlanForEditor(onlyFixed, true, false, true, true, custom, null))
        assertEquals(onlyFixed, reminderPlanForEditor(custom, true, true, false, false, custom, onlyFixed))
    }

    @Test fun editingExistingTasksPreservesClosedSwitchesAndAddsOnlyNewDefaults() {
        val empty = ReminderPlan()
        assertEquals(empty, reminderPlanForEditor(empty, false, true, false, true, custom, null))
        assertEquals(custom.forSchedule(true, false), reminderPlanForEditor(empty, false, true, true, true, custom, null))
        val old = ReminderPlan.legacy(false, true)
        assertEquals(old, reminderPlanForEditor(old, false, true, false, true, custom, null))
        assertEquals(old.items + custom.items.first(),
            reminderPlanForEditor(old, false, true, true, true, custom, null).items)
    }

    @Test fun mergingRangePreservesBothOffsetsAndTheStrongestNotificationForEachTime() {
        val start = ReminderSpec("start", -30)
        val due = ReminderSpec("due", -30, strength = "strong")
        val plan = ReminderPlan(listOf(start, fixed, due, ReminderSpec("start", 20)), 15)
        assertEquals(ReminderPlan(listOf(due, fixed, ReminderSpec("due", 20)), 15), plan.mergeIntoPoint())
    }

    @Test fun collapsingRangeReanchorsRetainedStartAndPreservesFixedAndStrength() {
        val plan = custom.copy(items = custom.items + fixed)
        assertEquals(ReminderPlan(listOf(ReminderSpec("due", -20), fixed), 15, 4), plan.keepPoint(true))
        assertEquals(ReminderPlan(listOf(ReminderSpec("due", -60), fixed), 15, 4), plan.keepPoint(false))
    }
}
