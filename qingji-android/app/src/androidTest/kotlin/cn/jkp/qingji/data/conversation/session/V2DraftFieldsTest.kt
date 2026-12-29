package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.idea.IdeaRepository
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V2DraftFieldsTest : V2FieldFixture() {
    @Test fun D001_titleAndNoteAreOneVersionAndOneFeedback() = scenario {
        val next = edit(range(),"title" to "去 YONEX 取拍子","note" to "三点后再去")
        val after = fields(next)
        assertEquals("去 YONEX 取拍子",after.getString("title"))
        assertEquals("三点后再去",after.getString("note"))
        assertEquals("19:00",after.getString("dueTime"))
        assertTrue(saved().isEmpty())
        confirm(next)
        assertEquals(listOf("去 YONEX 取拍子"),saved())
    }

    @Test fun D002_firstRangeEnablesBothRemindersAndKeepsSource() = scenario {
        val next = edit(newDraft("取拍子"),"startDate" to day,"startTime" to "15:00",
            "dueDate" to day,"dueTime" to "19:00")
        val after = fields(next)
        assertTrue(after.getBoolean("startReminder"))
        assertTrue(after.getBoolean("dueReminder"))
        assertEquals("manual",fact(next,"startTime").getString("source"))
        assertEquals("default",fact(next,"dueReminder").getString("source"))
        confirm(next)
        val task = tasks.observeTasks().first().single()
        assertEquals("15:00",task.startTime)
        assertEquals("19:00",task.dueTime)
        assertTrue(task.startReminder && task.dueReminder)
    }

    @Test fun D003_midnightRangeKeepsExplicitReminderOff() = scenario {
        val next = edit(newDraft("值班"),"startDate" to day,"startTime" to "22:30",
            "dueDate" to "2026-12-28","dueTime" to "01:15","dueReminder" to "false")
        val after = fields(next)
        assertTrue(after.getBoolean("startReminder"))
        assertFalse(after.getBoolean("dueReminder"))
        assertEquals("2026-12-28",after.getString("dueDate"))
        assertEquals("01:15",after.getString("dueTime"))
    }

    @Test fun D004_movingOnlyStartPastEndPreservesDuration() = scenario {
        val next = edit(range(),"startTime" to "22:30","note" to "改到晚上")
        val after = fields(next)
        assertEquals("2026-12-28",after.getString("dueDate"))
        assertEquals("02:30",after.getString("dueTime"))
        assertEquals("改到晚上",after.getString("note"))
        confirm(next)
        assertEquals("02:30",tasks.observeTasks().first().single().dueTime)
    }

    @Test fun D005_earlierDeadlineAlignsStartInCardAndRecord() = scenario {
        val next = edit(range(),"dueDate" to day,"dueTime" to "13:45")
        assertEquals("13:45",fields(next).getString("startTime"))
        confirm(next)
        val task = tasks.observeTasks().first().single()
        assertEquals("13:45",task.dueTime)
        assertEquals(task.startTime,task.dueTime)
    }

    @Test fun D006_dateOnlyHasNoInventedTime() = scenario {
        val next = edit(newDraft("团建"),"startDate" to day,"dueDate" to "2026-12-29")
        val after = fields(next)
        assertTrue(after.optString("startTime").isBlank() && after.optString("dueTime").isBlank())
        assertTrue(after.getBoolean("startReminder") && after.getBoolean("dueReminder"))
    }

    @Test fun D007_firstRepeatWithMultipleSlotsEnablesReminder() = scenario {
        val next = edit(newDraft("吃药"),"repeatRule" to daily,"note" to "饭后")
        assertEquals(daily,fields(next).getString("repeatRule"))
        assertTrue(fields(next).getBoolean("dueReminder"))
        confirm(next)
        assertEquals(daily,tasks.observeTasks().first().single().repeatRule)
    }

    @Test fun D008_ledgerCategoryAmountAndOccurrenceMoveTogether() = scenario {
        val card = entry()
        ledger.addCategory("交通")
        val next = edit(card,"amount" to "20.09","category" to "交通","occurred" to "2026-12-25T18:30")
        val after = fields(next)
        val instant = LocalDateTime.parse("2026-12-25T18:30").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(instant,after.getLong("timestamp"))
        assertEquals("打车",after.getString("title"))
        assertEquals("出门",after.getString("note"))
        assertEquals("交通",after.getString("category"))
        confirm(next)
        val item = requireNotNull(ledger.findEntry(requireNotNull(rows(next).single().targetId)))
        assertEquals(2009L,item.amountFen)
        assertEquals(instant,item.occurredTime)
    }

    @Test fun D009_refundAndTypeAreValidatedAsOneChange() = scenario {
        val next = edit(entry(),"refund" to "true","type" to "income","amount" to "6.15")
        assertTrue(fields(next).getBoolean("refund"))
        confirm(next)
        val item = requireNotNull(ledger.findEntry(requireNotNull(rows(next).single().targetId)))
        assertEquals("income",item.entryType)
        assertTrue(item.isRefund)
        assertEquals(615L,item.amountFen)
    }

    @Test fun D011_ideaTitleIsOptionalEditableAndClearable() = scenario {
        val titled = place(start("记想法带标题"), ToolCall("ideaTitle", "propose_idea",
            """{"title":"周末计划","content":"整理书单","tags":"阅读"}"""))
        assertEquals("周末计划", fields(titled).getString("title"))
        val next = edit(titled, "title" to "周日计划")
        assertEquals("周日计划", fields(next).getString("title"))
        assertEquals("整理书单", fields(next).getString("content"))
        confirm(next)
        val saved = IdeaRepository(db, clock).observeIdeas().first().single()
        assertEquals("周日计划", saved.idea.title)
        assertEquals("整理书单", saved.idea.content)

        val added = edit(idea(), "title" to "临时标题")
        assertEquals("临时标题", fields(added).getString("title"))
        val blank = edit(added, "title" to "")
        assertEquals("", fields(blank).optString("title"))
        confirm(blank)
        val ideas = IdeaRepository(db, clock).observeIdeas().first()
        assertEquals(2, ideas.size)
        assertTrue(ideas.any { it.idea.content == "整理书单" && it.idea.title == null })
    }

    @Test fun D010_ideaContentAndTagsAreAppliedOnce() = scenario {
        val next = edit(idea(),"content" to "周末阅读","tags" to "阅读，家庭, 阅读")
        assertEquals("阅读,家庭",fields(next).getString("tags"))
        val ideas = IdeaRepository(db,clock)
        assertTrue(ideas.observeIdeas().first().isEmpty())
        confirm(next)
        val item = ideas.observeIdeas().first().single()
        assertEquals("周末阅读",item.idea.content)
        assertEquals(2,item.tags.size)
    }
}
