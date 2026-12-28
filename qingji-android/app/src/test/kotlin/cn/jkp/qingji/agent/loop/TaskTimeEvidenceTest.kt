package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.normalizeTaskTime
import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 独立于固定 C 组的回归，注入错误候选值并检查字段依据和自动执行标志。 */
class TaskTimeEvidenceTest {
    private val now = LocalDateTime.parse("2026-12-26T21:13")
    private val tomorrow = "2026-12-27"
    private val daily = "DAILY|2026-12-27||15:30||"
    private val wrong = JSONObject().put("title","取拍子").put("dueDate","2027-01-08")
        .put("dueTime","15:30").put("dueReminder",true).put("explicit",true)

    private fun normalized(text: String, draft: JSONObject = wrong): JSONObject {
        assertNull(text,normalizeTaskTime(text,draft,now))
        return draft
    }
    private fun sources(text: String, draft: JSONObject) =
        taskOrigins(text,JSONObject().put("content",JSONObject().put("draft",draft).toString()),now)

    @Test fun fakeRepeatCannotBypassTimeOrSilence() {
        val text = "明天下午三点取拍子，不用提醒"
        val draft = normalized(text,wrong.put("repeatRule",daily))
        assertFalse(draft.has("repeatRule"))
        assertFalse(draft.getBoolean("explicit"))
        assertEquals(tomorrow,draft.getString("dueDate"))
        assertEquals("15:00",draft.getString("dueTime"))
        assertFalse(draft.getBoolean("dueReminder"))
        assertEquals("user",sources(text,draft)["dueReminder"])
    }
    @Test fun fakeRepeatWithRangePreservesBothEndpoints() {
        val text = "明天15:00到19:00打球，开始不用提醒"
        val draft = normalized(text,wrong.put("repeatRule",daily))
        assertEquals(tomorrow,draft.getString("startDate"))
        assertEquals(tomorrow,draft.getString("dueDate"))
        assertEquals("15:00",draft.getString("startTime"))
        assertEquals("19:00",draft.getString("dueTime"))
        assertFalse(draft.getBoolean("startReminder"))
        assertFalse(draft.has("dueReminder"))
        assertEquals("user",sources(text,draft)["startReminder"])
    }
    @Test fun fakeRepeatWithoutDateCannotSchedule() {
        val draft = normalized("添加待办取拍子",wrong.put("repeatRule",daily))
        assertFalse(draft.has("repeatRule") || draft.has("dueDate") || draft.has("dueTime") || draft.has("dueReminder"))
        assertFalse(draft.getBoolean("explicit"))
    }
    @Test fun negatedRepeatKeepsSingleDate() {
        val draft = normalized("明天取拍子，不要重复",wrong.put("repeatRule",daily))
        assertFalse(draft.has("repeatRule") || draft.has("dueTime"))
        assertEquals(tomorrow,draft.getString("dueDate"))
    }
    @Test fun repeatCanBeSilentEvenWhenModelMissesSwitch() {
        val text = "每天下午三点半取拍子，不需要提醒"
        val draft = normalized(text,JSONObject().put("title","取拍子").put("repeatRule",daily).put("dueReminder",true))
        assertEquals(daily,draft.getString("repeatRule"))
        assertFalse(draft.getBoolean("dueReminder"))
        assertEquals("user",sources(text,draft)["dueReminder"])
    }
    @Test fun repeatDefaultsToReminderUnlessUserSaysOtherwise() {
        val draft = normalized("每天下午三点半取拍子",
            JSONObject().put("title","取拍子").put("repeatRule",daily).put("dueReminder",false))
        assertFalse(draft.has("dueReminder"))
    }
    @Test fun missingRepeatDoesNotBecomeAutomaticOneOff() {
        assertNotNull(normalizeTaskTime("每天取拍子",wrong,now)?.question)
        assertFalse(wrong.getBoolean("explicit"))
    }
    @Test fun lowerBoundIncludesHalfHour() {
        val text = "明天下午三点半后取拍子"
        val draft = normalized(text)
        assertEquals("取拍子",draft.getString("title"))
        assertEquals("15:30",draft.getString("startTime"))
        assertEquals(tomorrow,draft.getString("startDate"))
        assertFalse(draft.has("dueTime") || draft.has("dueDate"))
        assertEquals("user",sources(text,draft)["startTime"])
    }
    @Test fun upperBoundIncludesQuarterHour() {
        val draft = normalized("明天下午三点一刻前取拍子")
        assertEquals("15:15",draft.getString("dueTime"))
        assertFalse(draft.has("startTime"))
    }
    @Test fun sameInstantKeepsBothBoundaries() {
        val text = "明天取拍子，开始和截止都是16:00"
        val draft = normalized(text)
        assertEquals("16:00",draft.getString("startTime"))
        assertEquals("16:00",draft.getString("dueTime"))
        assertEquals(4,sources(text,draft).values.count { it=="user" })
    }
    @Test fun explicitPointIncludesCalendarDate() {
        val text = "2027-01-04 14:20 到店取拍子"
        val draft = normalized(text)
        assertEquals("2027-01-04",draft.getString("dueDate"))
        assertEquals("14:20",draft.getString("dueTime"))
        assertEquals("user",sources(text,draft)["dueDate"])
    }
    @Test fun dateOnlyAfterVerbWinsOverModel() {
        val text = "取拍子，后天"
        val draft = normalized(text)
        assertEquals("2026-12-28",draft.getString("dueDate"))
        assertFalse(draft.has("dueTime"))
        assertEquals("user",sources(text,draft)["dueDate"])
    }
    @Test fun userTimeDoesNotProveAnotherFieldOrMistypedValue() {
        val source = sources("明天15:00后取拍子",
            wrong.put("startTime","15:00").put("startDate","2026-12-28").put("dueTime","15:00"))
        assertEquals("user",source["startTime"])
        assertEquals("model",source["startDate"])
        assertEquals("model",source["dueTime"])
        assertEquals("model",source["dueDate"])
    }
    @Test fun explicitLowerBoundNeverBecomesInferredDeadline() {
        val text = "明天去yonex取拍子，下午三点穿好，三点后再去"
        val draft = normalized(text)
        assertEquals("15:00",draft.getString("startTime"))
        assertFalse(draft.has("dueDate"))
        assertEquals(mapOf("startDate" to "user","startTime" to "user"),sources(text,draft))
    }
    @Test fun durationIsRelativeToSentAt() {
        val text = "三个小时后提醒我取拍子"
        val draft = normalized(text)
        assertEquals(tomorrow,draft.getString("dueDate"))
        assertEquals("00:13",draft.getString("dueTime"))
        assertEquals("user",sources(text,draft)["dueDate"])
    }
    @Test fun unsupportedMultipleActionsNeverGrantAutomaticWrite() {
        val text = "明天15:00到店，17:00去接人"
        val draft = normalized(text)
        assertFalse(draft.getBoolean("explicit"))
        assertFalse("user" in sources(text,draft).values)
    }
}
