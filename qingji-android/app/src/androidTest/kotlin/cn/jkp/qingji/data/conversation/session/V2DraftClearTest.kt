package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2DraftClearTest : V2FieldFixture() {
    @Test fun D011_clearStartRemovesOnlyItsTimeAndReminder() = scenario {
        val next = edit(range(),"startDate" to "")
        val after = fields(next)
        assertTrue(after.optString("startDate").isEmpty() && after.optString("startTime").isEmpty())
        assertFalse(after.optBoolean("startReminder"))
        assertEquals(day,after.getString("dueDate"))
        assertEquals("19:00",after.getString("dueTime"))
        assertTrue(after.getBoolean("dueReminder"))
    }

    @Test fun D012_clearDeadlineThroughReferenceKeepsStartAfterCommit() = scenario {
        val next = voice(range(),"dueDate","清空")
        val after = fields(next)
        assertTrue(after.optString("dueDate").isEmpty() && after.optString("dueTime").isEmpty())
        assertFalse(after.optBoolean("dueReminder"))
        confirm(next)
        val saved = tasks.observeTasks().first().single()
        assertNull(saved.dueDate)
        assertNull(saved.dueTime)
        assertEquals("15:00",saved.startTime)
        assertTrue(saved.startReminder)
    }

    @Test fun D013_clearClockPreservesDateAndDateReminder() = scenario {
        val next = voice(range(),"startTime","去掉")
        val after = fields(next)
        assertEquals(day,after.getString("startDate"))
        assertTrue(after.optString("startTime").isEmpty())
        assertTrue(after.getBoolean("startReminder"))
        assertEquals("19:00",after.getString("dueTime"))
    }

    @Test fun D014_clearBothDatesMakesTaskUnscheduled() = scenario {
        val next = edit(range(),"dueDate" to "","startDate" to "")
        confirm(next)
        val saved = tasks.observeTasks().first().single()
        assertNull(saved.startDate)
        assertNull(saved.startTime)
        assertNull(saved.dueDate)
        assertNull(saved.dueTime)
        assertFalse(saved.startReminder || saved.dueReminder)
        assertEquals("三点穿好",saved.note)
    }

    @Test fun D015_clearNoteDoesNotTouchTitleOrRange() = scenario {
        val next = voice(range(),"note","删除")
        val after = fields(next)
        assertTrue(after.optString("note").isEmpty())
        assertEquals("去取拍子",after.getString("title"))
        assertEquals("15:00",after.getString("startTime"))
        assertEquals("19:00",after.getString("dueTime"))
        assertTrue(events(next).last().content.orEmpty().contains("备注已清空"))
    }

    @Test fun D016_removeRepeatWithoutDateTurnsOffOnlyReminder() = scenario {
        val next = edit(repeating(),"repeatRule" to "")
        assertFalse(fields(next).optBoolean("dueReminder"))
        confirm(next)
        val saved = tasks.observeTasks().first().single()
        assertNull(saved.repeatRule)
        assertFalse(saved.dueReminder)
    }

    @Test fun D017_clearDateWithRepeatLeavesRecurringReminder() = scenario {
        val dated = edit(repeating(),"dueDate" to day,"dueTime" to "08:00")
        val next = edit(dated,"dueDate" to "")
        val after = fields(next)
        assertEquals(daily,after.getString("repeatRule"))
        assertTrue(after.getBoolean("dueReminder"))
        assertTrue(after.optString("dueTime").isEmpty())
    }

    @Test fun D018_ledgerMayClearOptionalTitleAndNoteTogether() = scenario {
        val next = edit(entry(),"title" to "","note" to "")
        confirm(next)
        val item = requireNotNull(ledger.findEntry(requireNotNull(rows(next).single().targetId)))
        assertNull(item.title)
        assertNull(item.note)
        assertEquals(1800L,item.amountFen)
    }

    @Test fun D019_clearTagReferencesNeedsConfirmationAndKeepsTag() = scenario {
        val ideas = IdeaRepository(db,clock)
        val id = ideas.save(null,IdeaInput("备忘",now,emptySet(),listOf("出行")))
        val card = place(start("修改备忘"),ToolCall("idea","propose_edit",
            """{"kind":"idea","id":$id,"content":"周末备忘"}"""))
        val next = voice(card,"tags","清空")
        assertTrue(events(next).last().content.orEmpty().contains("标签已清空"))
        assertEquals(1,requireNotNull(ideas.findWithTags(id)).tags.size)
        confirm(next)
        assertTrue(requireNotNull(ideas.findWithTags(id)).tags.isEmpty())
        assertEquals("出行",ideas.observeTags().first().single().name)
    }

    @Test fun D020_clearReminderSwitchDoesNotEraseItsDeadline() = scenario {
        val next = voice(range(),"dueReminder","清空")
        val after = fields(next)
        assertFalse(after.getBoolean("dueReminder"))
        assertTrue(after.getBoolean("startReminder"))
        assertEquals(day,after.getString("dueDate"))
        assertEquals("19:00",after.getString("dueTime"))
    }
}
