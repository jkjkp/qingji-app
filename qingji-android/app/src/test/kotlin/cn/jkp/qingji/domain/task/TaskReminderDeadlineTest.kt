package cn.jkp.qingji.domain.task

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 新建待办只有固定提醒时以最早提醒时刻作截止；已有起止或其他情况不改动。 */
class TaskReminderDeadlineTest {
    private val single = ReminderPlan(listOf(ReminderSpec("fixed", at = "2026-12-30T22:09", strength = "strong")))
    private val mixed = ReminderPlan(listOf(
        ReminderSpec("fixed", at = "2026-12-31T08:00"),
        ReminderSpec("fixed", at = "2026-12-30T22:09", strength = "important"),
    ))

    private fun draft(plan: ReminderPlan? = single, vararg extra: Pair<String, String>) = JSONObject()
        .put("title", "收衣服").also { row ->
            extra.forEach { (key, value) -> row.put(key, value) }
            if (plan != null) row.put("reminderPlan", plan.encode())
        }

    @Test fun fixedReminderBecomesDeadlineAndDueReminderKeepingStrength() {
        val row = draft()
        row.adoptReminderDeadline()
        assertEquals("2026-12-30", row.getString("dueDate"))
        assertEquals("22:09", row.getString("dueTime"))
        assertEquals("", row.optString("startDate"))
        val plan = ReminderPlan.decode(row.getString("reminderPlan"))
        assertEquals(listOf(ReminderSpec("due", strength = "strong")), plan.items)
        assertFalse(row.getBoolean("startReminder"))
        assertTrue(row.getBoolean("dueReminder"))
        val due = LocalDate.parse(row.getString("dueDate"))
        val time = LocalTime.parse(row.getString("dueTime"))
        assertEquals("今天", TaskTimeSections.section(null, null, due, time, LocalDateTime.parse("2026-12-30T21:31")))
        assertEquals("已逾期", TaskTimeSections.section(null, null, due, time, LocalDateTime.parse("2026-12-30T22:09")))
    }

    @Test fun onlyEarliestFixedTimeBecomesDeadlineAndOthersStayFixed() {
        val row = draft(mixed)
        row.adoptReminderDeadline()
        assertEquals("2026-12-30", row.getString("dueDate"))
        assertEquals("22:09", row.getString("dueTime"))
        val items = ReminderPlan.decode(row.getString("reminderPlan")).items
        assertEquals(ReminderSpec("fixed", at = "2026-12-31T08:00"), items[0])
        assertEquals(ReminderSpec("due", strength = "important"), items[1])
    }

    @Test fun adoptionIsIdempotent() {
        val row = draft()
        row.adoptReminderDeadline()
        val once = row.toString()
        row.adoptReminderDeadline()
        assertEquals(once, row.toString())
    }

    @Test fun scheduledOrRepeatingOrUnremindedDraftIsUntouched() {
        val start = draft(extra = arrayOf("startDate" to "2026-12-30", "startTime" to "15:00"))
        val due = draft(extra = arrayOf("dueDate" to "2026-12-30", "dueTime" to "18:00"))
        val repeat = draft(extra = arrayOf("repeatRule" to "DAILY|2026-12-30||08:00||"))
        val plain = draft(null)
        val dueOnly = draft(ReminderPlan(listOf(ReminderSpec("due", 0))))
        val all = listOf(start, due, repeat, plain, dueOnly)
        val before = all.map { it.toString() }
        all.forEach { it.adoptReminderDeadline() }
        assertEquals(before, all.map { it.toString() })
    }
}
