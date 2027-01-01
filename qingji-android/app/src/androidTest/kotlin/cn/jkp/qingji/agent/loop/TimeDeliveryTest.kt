package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.reminder.alerts
import cn.jkp.qingji.reminder.plan
import java.time.LocalTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 对照结构化参数、未确认的预览和落库后的提醒计划，不注册设备闹钟。 */
class TimeDeliveryTest : ActionFixture() {
    private val date = "2026-12-27"
    private val default = LocalTime.of(9, 0)

    @Test fun C071_onlyLowerBoundHasNoDeadline() = scenario {
        val rows = pending("明天去yonex取拍子，下午三点穿好，三点后再去",
            task("去yonex取拍子", "note" to "下午三点穿好，三点后再去",
                "startDate" to date, "startTime" to "15:00", "startReminder" to true))
        val draft = JSONObject(rows.single().payload).getJSONObject("after")
        assertEquals(date, draft.optString("startDate"))
        assertEquals("15:00", draft.optString("startTime"))
        assertTrue(draft.optString("dueDate").isBlank() && draft.optString("dueTime").isBlank())
        assertFalse(draft.optBoolean("dueReminder"))
        assertTrue(draft.optBoolean("startReminder"))
        assertTrue(taskList().isEmpty())
    }

    @Test fun C072_explicitRangeGeneratesTwoReminders() = scenario {
        commit("明天下午三点到七点取球拍", task("取球拍", "startDate" to date,"startTime" to "15:00","dueDate" to date, "dueTime" to "19:00"))
        val alerts = taskList().single().alerts(default, zone)
        assertEquals(listOf("开始", "截止"), alerts.map { it.kind })
        assertEquals(listOf(millis("${date}T15:00"), millis("${date}T19:00")), alerts.map { it.time })
    }

    @Test fun C073_dateOnlyUsesConfiguredTime() = scenario {
        commit("明天取快递", task("取快递", "dueDate" to date))
        val item = taskList().single()
        assertNull(item.dueTime)
        assertEquals(millis("${date}T10:15"), item.alerts(LocalTime.of(10, 15), zone).single().time)
    }

    @Test fun C074_coincidentRemindersAreMerged() = scenario {
        commit("27日交接，开始和截止都是16:00", task("交接", "startDate" to date, "dueDate" to date,
            "startTime" to "16:00", "dueTime" to "16:00"))
        val alert = taskList().single().alerts(default, zone).single()
        assertEquals("开始与截止", alert.kind)
        assertEquals(millis("${date}T16:00"), alert.time)
    }

    @Test fun C075_disablingOneEndIsRespected() = scenario {
        commit("明天15:00到19:00打球，开始不用提醒", task("打球", "startDate" to date,
            "dueDate" to date, "startTime" to "15:00", "dueTime" to "19:00", "startReminder" to false))
        val alert = taskList().single().alerts(default, zone).single()
        assertEquals("截止", alert.kind)
    }

    @Test fun C076_firstBoundaryInExistingTaskEnablesReminder() = scenario {
        val id = tasks.create("交材料", "")
        commit("把交材料截止定在明天16:00", edit(id, "dueDate" to date, "dueTime" to "16:00"))
        val saved = tasks.findActive(id)!!
        assertTrue(saved.dueReminder)
        assertFalse(saved.startReminder)
        assertEquals(millis("${date}T16:00"), saved.alerts(default, zone).single().time)
    }

    @Test fun C077_savedOptOutSurvivesTimeEdit() = scenario {
        val id = requireNotNull(tasks.saveRecord(null, TaskDetailsInput("交材料", "", "", "", date, "09:00")))
        commit("把交材料推迟至明天16点", edit(id, "dueTime" to "16:00"))
        val item = tasks.findActive(id)!!
        assertEquals("16:00", item.dueTime)
        assertTrue(item.alerts(default, zone).isEmpty())
    }

    @Test fun C078_multiSlotRepeat() = scenario {
        commit("明天起每天8点和20点记日记", task("记日记", "repeatRule" to "DAILY|$date||08:00,20:00||"))
        val item = taskList().single()
        val alerts = tasks.plan(item, emptySet(), now, zone, default, emptySet())
        assertEquals(listOf("$date 08:00", "$date 20:00"), alerts.map { it.occurrence })
        assertTrue(item.dueReminder)
    }

    @Test fun C079_weekdayRepeatSkipsCompletedSlot() = scenario {
        commit("每周一三五晚上八点跑步", task("跑步", "repeatRule" to "WEEKLY|$date|1,3,5|20:00||"))
        val item = taskList().single()
        val alerts = tasks.plan(item, setOf("2026-12-28 20:00"), now, zone, default, emptySet())
        assertEquals(listOf("2026-12-30 20:00", "2027-01-01 20:00"), alerts.map { it.occurrence })
    }

    @Test fun C080_silentRepeatDoesNotPlanAlerts() = scenario {
        commit("每天喝水，不用提醒", task("喝水", "repeatRule" to "DAILY|$date||10:00||", "dueReminder" to false))
        val item = taskList().single()
        assertFalse(item.dueReminder)
        assertTrue(tasks.plan(item, emptySet(), now, zone, default, emptySet()).isEmpty())
    }
}
