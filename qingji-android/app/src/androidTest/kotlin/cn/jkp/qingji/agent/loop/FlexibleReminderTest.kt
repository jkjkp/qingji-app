package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.domain.interaction.proposalSummary
import cn.jkp.qingji.domain.interaction.taskReminders
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.reminder.alerts
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime

class FlexibleReminderTest : ActionFixture() {
    private val day = "2026-12-27"
    private val fixed = ReminderSpec("fixed", at="${day}T18:00", strength="important")
    private val custom = ReminderPlan(listOf(ReminderSpec("start",30),fixed,ReminderSpec("due",-15,strength="strong")),30,4)
    private val body get() = JSONObject(custom.encode())

    @Test fun structuredEditShowsAllTimesAndRestoresThePriorStateWhenUndone() = scenario {
        val id = timed()
        val original = requireNotNull(tasks.findActive(id))
        assertNull(original.reminderPlan)
        val rows = pending("修改取拍子提醒为指定的三次",edit(id,"reminderPlan" to body))
        val review = proposalSummary(rows.single().payload,"propose_edit","task")
        for (text in listOf("开始后 30 分钟","18:00","截止前 15 分钟","重要","强提醒","最多 4 次"))
            assertTrue(review,text in review)
        assertFalse(review,"reminderPlan" in review || "intervalMinutes" in review)
        val saved = choose(rows).single()
        val actual = requireNotNull(tasks.findActive(id))
        assertEquals(custom,ReminderPlan.decode(requireNotNull(actual.reminderPlan)))
        assertFalse(actual.startReminder || actual.dueReminder)
        assertEquals(original.startTime,actual.startTime)
        assertEquals(original.dueTime,actual.dueTime)
        assertEquals(custom,JSONObject(saved.payload).getJSONObject("saved").taskReminders())
        var called = false
        val reply = receipt(listOf(saved)) { target,after ->
            called=true
            assertEquals(id,target)
            assertEquals(custom,after.taskReminders())
            "排期已核实"
        }
        assertTrue(called)
        assertTrue(reply.getString("content").contains("排期已核实"))
        val query = read(call("query_tasks","keyword" to "取拍子")).getJSONArray("items").getJSONObject(0)
        assertEquals(custom,ReminderPlan.decode(query.getJSONObject("reminderPlan").toString()))
        undo(saved)
        val reset = requireNotNull(tasks.findActive(id))
        assertTrue(reset.startReminder && reset.dueReminder)
        assertNull(reset.reminderPlan)
    }

    @Test fun newTaskWithOnlyReminderTimeBecomesDeadlineAndDueReminder() = scenario {
        val plan = ReminderPlan(listOf(fixed))
        val row = commit("提醒我明天下午六点取拍子",task("取拍子","reminderPlan" to JSONObject(plan.encode())))
        val item = taskList().single()
        assertNull(item.startDate)
        assertEquals(day,item.dueDate)
        assertEquals("18:00",item.dueTime)
        assertNull(item.repeatRule)
        assertEquals(listOf(ReminderSpec("due", strength="important")),ReminderPlan.decode(item.reminderPlan!!).items)
        assertTrue(item.dueReminder && !item.startReminder)
        assertEquals(millis(fixed.at),item.alerts(LocalTime.NOON,zone).single().time)
        assertTrue(JSONObject(row.payload).getJSONObject("saved").taskReminders().items.isNotEmpty())
    }

    @Test fun unscheduledExistingTaskKeepsIndependentReminderWithoutDates() = scenario {
        val id = requireNotNull(tasks.saveRecord(null,TaskDetailsInput("取拍子","","","","","")))
        val plan = ReminderPlan(listOf(fixed))
        commit("给取拍子指定一个独立提醒",edit(id,"reminderPlan" to JSONObject(plan.encode())))
        val item = requireNotNull(tasks.findActive(id))
        assertTrue(item.startDate==null && item.dueDate==null && item.repeatRule==null)
        assertEquals(plan,ReminderPlan.decode(item.reminderPlan!!))
        assertEquals(millis(fixed.at),item.alerts(LocalTime.NOON,zone).single().time)
    }

    @Test fun offsetReminderUsesMeetingTime() = scenario {
        val saved = commit("明天下午三点开会，提前半小时提醒我",
            task("开会","dueDate" to day,"dueTime" to "15:00",
                "reminderPlan" to JSONObject(ReminderPlan(listOf(ReminderSpec("due",-30))).encode())))
        val item = requireNotNull(tasks.findActive(saved.targetId!!))
        assertEquals("15:00",item.dueTime)
        assertNull(item.note)
        assertEquals(listOf(ReminderSpec("due",-30)),ReminderPlan.decode(item.reminderPlan!!).items)
        assertEquals(millis("${day}T14:30"),item.alerts(LocalTime.NOON,zone).single().time)
    }

    @Test fun shiftingTaskDatesKeepsTheFixedTimeAndAllOffsets() = scenario {
        val id = timed()
        commit("给取拍子设置三次提醒",edit(id,"reminderPlan" to body))
        commit("把取拍子改到后天",edit(id,"postponeTo" to "2026-12-28"))
        val next = requireNotNull(tasks.findActive(id))
        assertEquals("2026-12-28",next.startDate)
        assertEquals(custom,ReminderPlan.decode(next.reminderPlan!!))
        val expected = listOf(millis(fixed.at),millis("2026-12-28T15:30"),millis("2026-12-28T18:45"))
        assertEquals(expected,next.alerts(LocalTime.NOON,zone).map { it.time }.sorted())
    }

    @Test fun malformedUnknownOrUnanchoredRulesCannotBeCommitted() = scenario {
        val bad = listOf(body.put("unknown",true),body.put("maxRepeats","5"),body.put("intervalMinutes",10081),
            JSONObject("""{"items":[{"anchor":"fixed","at":"2026-12-28T25:00"}]}"""),
            JSONObject("""{"items":[{"anchor":"start","minutes":1.2}]}"""),
            JSONObject("""{"items":[{"anchor":"start","unknown":0}]}"""))
        for (value in bad) assertTrue(tools.prepare(task("取拍子","reminderPlan" to value)).run().has("error"))
        reject("安排独立提醒",task("取拍子","reminderPlan" to body))
        reject("安排过去的提醒",task("取拍子","reminderPlan" to
            JSONObject("""{"items":[{"anchor":"fixed","at":"2026-12-25T12:00"}]}""")))
    }
}
