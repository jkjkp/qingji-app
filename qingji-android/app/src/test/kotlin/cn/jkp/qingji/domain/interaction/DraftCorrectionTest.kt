package cn.jkp.qingji.domain.interaction

import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftCorrectionTest {
    private val now = LocalDateTime.parse("2026-12-22T13:44")
    @Test fun initialTaskUsesSpokenDateAndWholeAction() {
        for ((text,title,date) in listOf(
            Triple("晚上回宿舍带肥皂","回宿舍带肥皂",""),
            Triple("今晚回宿舍带肥皂","回宿舍带肥皂","2026-12-22"),
            Triple("明天晚上买牛奶","买牛奶","2026-12-23"),
            Triple("晚上9点50回宿舍带肥皂","回宿舍带肥皂","2026-12-22"),
            Triple("回宿舍带肥皂","回宿舍带肥皂",""),
        )) {
            val draft = JSONObject().put("title",title.takeLast(3)).put("note",text)
            if (text.startsWith("晚上")) draft.put("startDate","2026-12-30").put("startReminder",true)
            normalizeNewTask(text,draft,now)
            assertEquals(title,draft.getString("title"))
            assertEquals(date,draft.optString("dueDate"))
            assertTrue(!draft.has("startDate") && !draft.has("startReminder") && !draft.has("note"))
        }
    }

    @Test fun complexOrQuotedTitlesAreUntouched() {
        for (text in listOf("每周三晚上跑步","晚上好","明天上午9点到晚上8点值班","读《今晚》","提醒我明天提交报告")) {
            val draft = JSONObject().put("title","报告").put("note","保留")
            val before = draft.toString()
            normalizeNewTask(text,draft,now)
            assertEquals(before,draft.toString())
        }
    }

    private val empty = JSONObject()
    private val morning = JSONObject("""{"dueDate":"2026-12-23","dueTime":"09:50","dueReminder":true}""")
    private fun parse(text:String, current:JSONObject=empty, hint:String?=null) =
        requireNotNull(draftPatch("task",current,text,now,hint))

    @Test fun inferredPeriodNeverCreatesAnExactTime() {
        val hint = initialPeriod("晚上回宿舍带肥皂",now)
        assertEquals("2026-12-22 晚上",hint)
        assertNull(initialPeriod("晚上9点50回宿舍",now))
        assertNull(initialPeriod("每天下午回宿舍",now))
        assertEquals("21:50",parse("设置为9点50提醒",hint=hint).fields["dueTime"])
        assertEquals("09:50",parse("明天上午9点50提醒",hint=hint).fields["dueTime"])
        assertEquals(listOf("19:00","20:00","21:00"),parse("今晚提醒我").options)
    }

    @Test fun explicitDayAndPeriodOverrideEarlierDraft() {
        val change = parse("后天晚上",morning).fields
        assertEquals("2026-12-24",change["dueDate"])
        assertEquals("21:50",change["dueTime"])
        assertEquals("10:00",parse("改成十点",morning).fields["dueTime"])
        assertEquals("09:20",parse("提前半小时",morning).fields["dueTime"])
        assertTrue("dueReminder" !in change)
        assertEquals("false",parse("不用提醒",morning).fields["dueReminder"])
        assertEquals("2026-12-23",parse("明天").fields["dueDate"])
    }

    @Test fun ambiguousOrPastTimesAreNotRolledOver() {
        assertEquals(listOf("2026-12-22 21:50","2026-12-23 09:50"),parse("9点50提醒").options)
        for (text in listOf("今天上午9点50提醒","今天09:50","昨天","25点","09:60")) {
            assertNotNull(text,parse(text).question)
            assertTrue(parse(text).fields.isEmpty())
        }
        assertEquals("2027-01-10",parse("2027-01-10 19:00").fields["dueDate"])
        assertNotNull(parse("2027-13-32 19:00").question)
        assertNull(draftPatch("task",morning,"明天买洗衣液",now))
    }

    @Test fun verificationNeverMatchesNewInstructions() {
        for (text in listOf("？你确定设置了？","真的添加了吗","为什么没看到","提醒打开了吗","设置的是几点","刚才那条记录在哪里")) {
            assertTrue(text,isVerification(text))
        }
        assertTrue(!isVerification("设置为9点50提醒"))
    }

    @Test fun entryTitleAndNoteAreIndependent() {
        val entry = JSONObject().put("title", "午饭").put("note", "楼下")
        assertEquals(mapOf("title" to "晚饭"), draftPatch("entry",entry,"标题改成晚饭",now)?.fields)
        assertEquals(mapOf("note" to "海底捞"), draftPatch("entry",entry,"备注改为海底捞",now)?.fields)
        assertEquals(mapOf("title" to "晚饭"), draftPatch("idea",empty,"标题改为晚饭",now)?.fields)
    }

    @Test fun ideaCanCorrectTitleAndContentOnly() {
        val idea = JSONObject().put("title", "旧标题").put("content", "正文")
        assertEquals(mapOf("title" to "新标题"), draftPatch("idea", idea, "标题改为新标题", now)?.fields)
        assertEquals(mapOf("content" to "新正文"), draftPatch("idea", idea, "内容改成新正文", now)?.fields)
        assertNull(draftPatch("idea", idea, "分类改成餐饮", now))
    }

    @Test fun amountAndCategoryKeepTheOtherFields() {
        for (text in listOf("金额是15，不是50","不是14，是15","改成15元")) {
            assertEquals(mapOf("amount" to "15"), draftPatch("entry",empty,text,now)?.fields)
        }
        assertNull(draftPatch("idea",empty,"分类改成餐饮",now))
    }
}
