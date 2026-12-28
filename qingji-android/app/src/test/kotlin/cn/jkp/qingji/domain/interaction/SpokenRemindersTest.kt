package cn.jkp.qingji.domain.interaction

import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class SpokenRemindersTest {
    private val now = LocalDateTime.parse("2026-12-26T14:00")
    private val start = JSONObject("""{"startDate":"2026-12-27","startTime":"15:00","startReminder":true}""")
    private val range = JSONObject(start.toString()).put("dueDate","2026-12-27").put("dueTime","19:00")
    private fun plan(item:JSONObject, text:String, state: JSONObject?=null):ReminderPlan {
        val result = requireNotNull(reminderAnswer(item,text,now,state)) { text }
        assertEquals(text,"",result.question)
        assertEquals(setOf("reminderPlan"),result.fields.keys)
        return ReminderPlan.decode(result.fields.getValue("reminderPlan"))
    }
    private fun normalize(text:String, draft:JSONObject=JSONObject().put("title","待办")):JSONObject {
        assertNull(text,normalizeTaskTime(text,draft,now))
        return draft
    }

    @Test fun directOrClarifiedTimeDoesNotChangeTheBoundary() {
        val asked = requireNotNull(reminderAnswer(start,"晚饭时间提醒",now))
        assertTrue(asked.question.contains("几点"))
        val expected = listOf(ReminderSpec("fixed",at="2026-12-27T18:00"))
        assertEquals(expected,plan(start,"六点",asked.pending).items)
        assertEquals(expected,plan(start,"晚饭六点提醒我").items)
        assertEquals(expected,plan(start,"晚上六点提醒").items)
    }

    @Test fun multipleClocksAndOneTask() {
        val result = normalize("晚上八点交电费，七点提醒一次，七点五十再提醒一次")
        assertEquals("20:00",result.getString("dueTime"))
        assertEquals(listOf("2026-12-26T19:00","2026-12-26T19:50"),result.taskReminders().items.map { it.at })
        assertFalse(result.has("repeatRule"))
    }

    @Test fun offsetAndFixedTimeMayCoexist() {
        val due = JSONObject("""{"title":"交报告","dueDate":"2027-01-01"}""")
        val result = normalize("周五交报告，提前两天和当天早上九点提醒我",due)
        assertEquals(listOf(ReminderSpec("due",-2880),ReminderSpec("fixed",at="2027-01-01T09:00")),
            result.taskReminders().items)
    }

    @Test fun offsetDoesNotChangeSchedule() {
        val result = normalize("明天下午三点开会，提前半小时提醒我")
        assertEquals("15:00",result.getString("dueTime"))
        assertEquals(listOf(ReminderSpec("due",-30)),result.taskReminders().items)
        assertEquals(listOf(ReminderSpec("start",60)),plan(range,"开始后1小时提醒").items)
        assertEquals(listOf(ReminderSpec("due",-15)),plan(range,"截止前15分钟提醒").items)
        assertTrue(requireNotNull(reminderAnswer(range,"提前半小时提醒我",now)).pending!=null)
    }

    @Test fun persistenceUsesExistingRemindersWithoutAddingTaskRecurrence() {
        val plan = plan(start,"如果我还没完成，每隔半小时提醒我一次，最多5次")
        assertEquals(30,plan.intervalMinutes)
        assertEquals(5,plan.maxRepeats)
        assertTrue(plan.startReminder)
        assertEquals(1,plan.items.size)
    }

    @Test fun explicitReminderOverridesTheDefaults() {
        val plan = plan(start,"晚上7点强提醒")
        assertEquals(ReminderSpec("fixed",at="2026-12-27T19:00",strength="strong"),plan.items.single())
        val revised = JSONObject(start.toString()).put("reminderPlan",plan.encode())
        val added = plan(revised,"再加上开始前30分钟提醒")
        assertEquals(2,added.items.size)
        assertTrue(plan(revised,"不用提醒").items.isEmpty())
        assertTrue(added.reviewText().contains("强提醒"))
    }

    @Test fun noScheduleAndTwoAmbiguousTimesRequireClarification() {
        val pending = requireNotNull(reminderAnswer(JSONObject(),"早上和下班时各提醒一次",now,
            JSONObject().put("date","2026-12-27"))).pending
        assertNotNull(pending)
        val result = plan(JSONObject(),"08:00、18:00",pending)
        assertEquals(listOf("2026-12-27T08:00","2026-12-27T18:00"),result.items.map { it.at })
        val noDate = requireNotNull(reminderAnswer(JSONObject(),"下午六点提醒",now))
        assertNotNull(noDate.pending)
        assertEquals("2026-12-27T18:00",plan(JSONObject(),"明天",noDate.pending).items.single().at)
    }

    @Test fun explicitReplacementOfAnIndependentAlertCanSetABoundary() {
        val independent = JSONObject(start.toString()).put("reminderPlan",plan(start,"晚上六点提醒").encode())
        val result = requireNotNull(reminderAnswer(independent,"改成晚上六点开始提醒",now))
        assertEquals("18:00",result.fields["startTime"])
        assertEquals(listOf(ReminderSpec("start")),ReminderPlan.decode(result.fields.getValue("reminderPlan")).items)
        assertEquals("2026-12-27T19:00",plan(independent,"提醒时间改到晚上七点").items.single().at)
    }

    @Test fun independentStrengthsAndPastOffsets() {
        val result = plan(range,"开始前20分钟普通提醒，截止前10分钟强提醒")
        assertEquals(listOf(ReminderSpec("start",-20),ReminderSpec("due",-10,strength="strong")),result.items)
        assertNotNull(requireNotNull(reminderAnswer(range,"开始前两天提醒",now)).pending)
    }

    @Test fun explicitFixedReminderDoesNotCreateAPhantomDeadline() {
        val body = ReminderPlan(listOf(ReminderSpec("fixed",at="2026-12-27T18:00")))
        val model = JSONObject().put("title","买牛奶").put("reminderPlan",body.encode())
        val result = normalize("明天晚上六点单独提醒我买牛奶",model)
        assertFalse(result.has("dueDate") || result.has("dueTime") || result.has("startDate"))
        assertEquals(body,result.taskReminders())
        val meeting = normalize("明天下午三点开会提前半小时提醒我")
        assertEquals("15:00",meeting.getString("dueTime"))
        assertEquals(listOf(ReminderSpec("due",-30)),meeting.taskReminders().items)
    }

    @Test fun unrelatedClausesAndBadTimesNeverBecomeReminders() {
        for (text in listOf("开会时提醒小李","下午３点买菜","明天去买牛奶","晚饭前记账","今天14:01提醒我去学校"))
            assertFalse(text,reminderOnly(text))
        for (text in listOf("今天13:00提醒我","25:60提醒","提前999999天提醒","每隔0分钟提醒一次")) {
            val answer = requireNotNull(reminderAnswer(range,text,now)) { text }
            assertTrue(text,answer.fields.isEmpty() && answer.pending!=null)
        }
        val injected = JSONObject().put("title","取件").put("reminderPlan",ReminderPlan.legacy(true,true).encode())
        assertFalse(normalize("明天取件",injected).has("reminderPlan"))
    }
}
