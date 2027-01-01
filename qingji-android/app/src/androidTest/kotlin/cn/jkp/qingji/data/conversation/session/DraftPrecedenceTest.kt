package cn.jkp.qingji.data.conversation.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftPrecedenceTest : FieldFixture() {
    @Test fun D021_modelCannotOverwriteManualTitleOrApplyOtherHalf() = scenario {
        val edited = edit(range(),"title" to "去北门取拍子")
        val stored = rows(edited)
        rejected { model(edited,"下午安排",mapOf("note" to "新建议","title" to "去东门取拍子")) }
        assertEquals(edited,current(edited))
        assertEquals(stored,rows(edited))
        assertEquals("manual",fact(edited,"title").getString("source"))
    }

    @Test fun D022_userInstructionCanOverrideManualTextInPlace() = scenario {
        val edited = edit(newDraft("取拍子"),"title" to "北门取拍子")
        val next = voice(edited,"title","改为西门取拍子","西门取拍子")
        assertEquals("西门取拍子",fields(next).getString("title"))
        assertEquals("user",fact(next,"title").getString("source"))
        val last = events(next).last { it.role == "user" }
        assertEquals(last.id,fact(next,"title").getLong("messageId"))
    }

    @Test fun D023_unrelatedModelEditPreservesManualNoteAndProvenance() = scenario {
        val edited = edit(range(),"note" to "到店先打电话")
        val factBefore = fact(edited,"note").toString()
        val next = model(edited,"标题改为到店取拍",mapOf("title" to "到店取拍"),mapOf("title" to "user"))
        assertEquals("到店取拍",fields(next).getString("title"))
        assertEquals("到店先打电话",fields(next).getString("note"))
        assertEquals(factBefore,fact(next,"note").toString())
    }

    @Test fun D024_anExplicitNewAmountMayReplaceManualAmount() = scenario {
        val edited = edit(entry(),"amount" to "19.20")
        val next = model(edited,"改成 25.60 元，备注改单程",
            mapOf("amount" to "25.60","note" to "单程"),mapOf("amount" to "user","note" to "user"))
        assertEquals("25.60",fields(next).getString("amount"))
        assertEquals("单程",fields(next).getString("note"))
        assertEquals("user",fact(next,"amount").getString("source"))
        assertEquals(edited.revision+1,next.revision)
    }

    @Test fun D025_earlyManualOptOutSurvivesFirstDateAssignment() = scenario {
        val edited = edit(newDraft("出门"),"dueReminder" to "false")
        val next = edit(edited,"dueDate" to day,"dueTime" to "08:00")
        assertFalse(fields(next).getBoolean("dueReminder"))
        assertEquals("manual",fact(next,"dueReminder").getString("source"))
    }

    @Test fun D026_manualOptOutSurvivesContextBasedTimeChange() = scenario {
        val edited = edit(range(),"startReminder" to "false")
        val next = model(edited,"推迟到三点半",mapOf("startDate" to day,"startTime" to "15:30"),
            mapOf("startDate" to "context","startTime" to "user"))
        val after = fields(next)
        assertFalse(after.getBoolean("startReminder"))
        assertTrue(after.getBoolean("dueReminder"))
        assertEquals("15:30",after.getString("startTime"))
    }

    @Test fun D027_manualTimeDoesNotPreventExplicitRemovalOfWholeBoundary() = scenario {
        val edited = edit(range(),"dueTime" to "18:30","dueReminder" to "true")
        val next = voice(edited,"dueDate","清空")
        val after = fields(next)
        assertTrue(after.optString("dueTime").isEmpty())
        assertFalse(after.optBoolean("dueReminder"))
        assertEquals("15:00",after.getString("startTime"))
    }

    @Test fun D028_inferredPushCannotShiftManuallyEditedDeadline() = scenario {
        val edited = edit(range(),"dueTime" to "18:30")
        rejected { model(edited,"晚一点吧",mapOf("startTime" to "20:00")) }
        assertEquals("18:30",fields(edited).getString("dueTime"))
        assertEquals("15:00",fields(edited).getString("startTime"))
        assertEquals(edited,current(edited))
    }

    @Test fun D029_explicitSameValueCanProtectExistingModelSuggestion() = scenario {
        val edited = edit(range(),"startTime" to "15:00")
        assertEquals("manual",fact(edited,"startTime").getString("source"))
        rejected { model(edited,"看着来",mapOf("startTime" to "15:30"),mapOf("startTime" to "model")) }
        assertEquals("15:00",fields(edited).getString("startTime"))
    }

    @Test fun D030_modelCannotImpersonateManualOrigin() = scenario {
        val edited = edit(idea(),"tags" to "个人")
        rejected { model(edited,"整理一下",mapOf("tags" to "公开"),mapOf("tags" to "manual")) }
        assertEquals("个人",fields(edited).getString("tags"))
        assertEquals("manual",fact(edited,"tags").getString("source"))
    }
}
