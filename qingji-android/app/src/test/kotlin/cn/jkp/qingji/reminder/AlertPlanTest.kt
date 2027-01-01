package cn.jkp.qingji.reminder

import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.task.PeriodKind
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.task.RepeatRule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AlertPlanTest {
    private val zone = ZoneOffset.UTC
    private val hour = LocalTime.of(9, 0)
    private val day = LocalDate.of(2027, 1, 3)
    private val base = TaskEntity(id = 8, title = "取拍子", startDate = "$day", startTime = "15:00",
        dueDate = "$day", dueTime = "19:00", createTime = 1, updateTime = 1)
    private fun time(clock: String, date: LocalDate = day) = Instant.parse("${date}T${clock}:00Z").toEpochMilli()
    private fun fixed(clock: String) = ReminderSpec("fixed", at = "${day}T$clock")
    private fun TaskEntity.at(plan: ReminderPlan) = copy(reminderPlan = plan.encode()).alerts(hour, zone)

    @Test fun lunarNewYearAdvanceAcrossYearAndIndependentCompletion() {
        val rule = RepeatRule(PeriodKind.YEARLY, LocalDate.of(2026,1,1), setOf(1), setOf(hour),
            lunar = cn.jkp.qingji.domain.calendar.LunarPattern(1, cn.jkp.qingji.domain.calendar.LeapPolicy.REGULAR))
        val plan = ReminderPlan(listOf(ReminderSpec("due", -60 * 1440), ReminderSpec("due")))
        fun upcoming(done: Set<String>) = repeatAlerts(base.copy(repeatRule = rule.encode()), rule, plan, done,
            Instant.parse("2026-12-01T00:00:00Z").toEpochMilli(), zone, hour, emptySet(), emptySet(), 0)
        val slot = "2027-02-06 09:00"
        assertEquals(listOf("2026-12-08T09:00:00Z", "2027-02-06T09:00:00Z"), upcoming(emptySet())
            .filter { it.occurrence == slot }.map { Instant.ofEpochMilli(it.time).toString() })
        assertEquals(" · 事项 2027-02-06 农历正月初一", upcoming(emptySet()).first().lunarLabel())
        assertTrue(upcoming(setOf(slot)).first().occurrence.startsWith("2028-"))
    }

    @Test fun oneTaskWithMultipleRemindersAndOneCompletion() {
        val plan = ReminderPlan(listOf(ReminderSpec("due", -15), fixed("18:00"), ReminderSpec("start")), 30, 2)
        val alerts = base.at(plan)
        assertEquals(listOf(time("15:00"), time("18:00"), time("18:45")), alerts.map { it.time })
        assertEquals(listOf(0, 0, 30), alerts.map { it.intervalMinutes })
        assertTrue(alerts.all { it.occurrence == "once" })
        assertTrue(base.copy(completedTime = 1).at(plan).isEmpty())
        assertTrue(base.copy(isDeleted = true).at(plan).isEmpty())
        assertEquals(plan, ReminderPlan.decode(plan.encode()))
    }

    @Test fun postponingMovesOnlyRelativeRulesAcrossDays() {
        val plan = ReminderPlan(listOf(ReminderSpec("start", -1440), fixed("18:00"), ReminderSpec("due", 345)))
        assertEquals(listOf(time("15:00", day.minusDays(1)), time("18:00"), time("00:45", day.plusDays(1))),
            base.at(plan).map { it.time })
        val moved = base.copy(startDate = "${day.plusDays(2)}", dueDate = "${day.plusDays(2)}")
        assertEquals(listOf(time("18:00"), time("15:00", day.plusDays(1)), time("00:45", day.plusDays(3))),
            moved.at(plan).map { it.time })
    }

    @Test fun sameMomentKeepsStrongestAndOldKeysSurviveUpgrade() {
        val plan = ReminderPlan(listOf(fixed("15:00"), ReminderSpec("due", -240, strength = "strong"),
            ReminderSpec("start", strength = "important")), 1)
        val merged = base.at(plan).single()
        assertEquals("strong", merged.strength)
        assertEquals(1, merged.intervalMinutes)
        assertEquals("8/开始/once/${time("15:00")}", merged.key)
        assertEquals(base.copy(startReminder = true).alerts(hour, zone).single().key, merged.key)
        assertEquals(time("08:45"), base.copy(dueTime = null).at(ReminderPlan(listOf(ReminderSpec("due", -15)))).single().time)
    }

    @Test fun unscheduledTaskOnlyAllowsFixedAndDisabledPlans() {
        val plan = ReminderPlan(listOf(fixed("18:00")))
        val details = TaskDetailsInput("取拍子", "", "", "", "", "", reminderPlan = plan.encode())
        assertFalse(details.validated().dueReminder)
        assertEquals(time("18:00"), base.copy(startDate = null, dueDate = null).at(plan).single().time)
        assertTrue(base.copy(startReminder = true).at(ReminderPlan()).isEmpty())
        for (raw in listOf("{}", """{"items":[{"anchor":"fixed","at":"2027-02-29T19:00"}]}""",
            """{"items":[{"anchor":"due","minutes":0.1}]}""", """{"items":[{"anchor":"due","minutes":10000000}]}""",
            """{"items":[],"intervalMinutes":3}""", ReminderPlan.legacy(true, false).encode())) {
            assertThrows(IllegalArgumentException::class.java) { details.copy(reminderPlan = raw).validated() }
        }
    }

    @Test fun registrationChecksEveryCustomTimeEvenIfBothSwitchesOff() {
        val plan = ReminderPlan(listOf(fixed("18:00"), fixed("17:00")))
        val record = JSONObject().put("reminderPlan", plan.encode())
        val keys = base.at(plan).map { it.key }.toSet()
        fun report(set: Set<String>) = deliveryReport(8, record, ReminderHealth(true, true, true, true, true, false),
            set, false, "09:00", time("16:00"), zone)
        assertEquals(ReminderAction.Retry, report(keys.take(1).toSet()).action)
        assertNull(report(keys).action)
        assertEquals(2, Regex("已登记排期").findAll(report(keys).text).count())
    }

    private val rule = RepeatRule(PeriodKind.DAILY, day, times = setOf(LocalTime.NOON, LocalTime.of(18, 0)))

    @Test fun fixedReminderNeedsAnOccurrenceBeforeRepeatEnds() {
        val weekly = RepeatRule(PeriodKind.WEEKLY, day, days = setOf(day.dayOfWeek.value), end = day.plusDays(3))
        val details = TaskDetailsInput("取拍子", "", "", "", "", "", repeatRule = weekly.encode())
        fun withReminder(date: LocalDate) = details.copy(reminderPlan =
            ReminderPlan(listOf(ReminderSpec("fixed", at = "${date}T18:00"))).encode()).validated()
        withReminder(day)
        withReminder(day.minusDays(1))
        assertThrows(IllegalArgumentException::class.java) { withReminder(day.plusDays(1)) }
    }

    private fun repeat(plan: ReminderPlan, marks: Set<String> = emptySet(), now: Long = time("00:00"),
                       retained: Set<String> = emptySet(), selected: RepeatRule = rule, count: Int = 0) =
        repeatAlerts(base, selected, plan, marks, now, zone, hour, retained, retained, count)

    @Test fun repeatSeparateSlotsFixedOnceAndCompletedSlotNeverRebinds() {
        val plan = ReminderPlan(listOf(fixed("10:00"), ReminderSpec("due", -15), ReminderSpec("due")), 30)
        val first = rule.slots(day)[0]
        assertEquals(listOf(time("10:00"), time("11:45"), time("12:00")),
            repeat(plan).filter { it.occurrence == first }.map { it.time })
        assertEquals(2, repeat(plan).count { it.intervalMinutes == 30 })
        val marked = repeat(plan, setOf(first))
        assertTrue(marked.none { it.occurrence == first || it.kind == "自定义" })
        assertEquals(time("17:45"), marked.first().time)
    }

    @Test fun longOffsetsSlideWindowAndCrossDaySnoozeHasStableOccurrence() {
        val plan = ReminderPlan(listOf(ReminderSpec("due", -14400), ReminderSpec("due", 1500)))
        val key = repeat(plan).first()
        assertEquals("${day.plusDays(10)} 12:00", key.occurrence)
        val later = time("13:00", day.plusDays(3))
        assertTrue(repeat(plan, now = later, retained = setOf(key.key)).any { it == key })
        assertTrue(repeat(plan, setOf(key.occurrence), later, setOf(key.key)).none { it == key })
        assertTrue(repeat(plan, now = later).any { it.time == time("19:00", day.plusDays(3)) })
    }

    @Test fun quotaStopsForCurrentCycleAndSchedulesNext() {
        val plan = ReminderPlan(listOf(fixed("18:00"), ReminderSpec("due", -30)))
        val weekly = RepeatRule(PeriodKind.WEEKLY, day, quota = 2)
        assertEquals(time("08:30"), repeat(plan, selected = weekly).first().time)
        assertEquals(time("08:30", day.plusDays(1)), repeat(plan, selected = weekly, count = 2).first().time)
    }

    @Test fun quotaSkipsEarlyRemindersInsideAnAlreadyCompletedCycle() {
        val weekly = RepeatRule(PeriodKind.WEEKLY, day, quota = 2)
        val early = ReminderPlan(listOf(ReminderSpec("due", -1440)))
        val first = repeat(early, selected = weekly, count = 2).first()
        assertEquals(time("09:00", day.plusDays(1)), first.time)
    }

    @Test fun quotaKeepsAnAlarmDelayedPastMidnightUntilItFires() {
        val weekly = RepeatRule(PeriodKind.WEEKLY, day, quota = 2)
        val delayed = ReminderPlan(listOf(ReminderSpec("due", 960)))
        val nextDay = day.plusDays(1)
        val key = repeat(delayed, selected = weekly).first()
        assertEquals(time("01:00", nextDay), key.time)
        val atFire = repeat(delayed, selected = weekly, now = key.time, retained = setOf(key.key))
        assertTrue(atFire.contains(key))
    }
}
