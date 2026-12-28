package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.legacyV2Params
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.task.TaskDetailsInput
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 对照首张修改卡、后续草稿工具读取的内容、保存回执以及真实业务行。 */
class V2SchedulePreviewTest : V2ActionFixture() {
    private val date = "2026-12-27"
    private val next = "2026-12-28"
    private fun schedule(data: JSONObject) =
        listOf("startDate","startTime","dueDate","dueTime").map(data::optString)

    private suspend fun verify(row: SessionProposal, expected: List<String>, vararg changes: String) {
        val cid = row.conversationId
        db.sessions.store.trimCache()
        val payload = JSONObject(row.payload)
        val item = writes.pendingDrafts(cid).single()
        val summary = JSONObject(item.card.definition).getJSONArray("items").getJSONObject(0).getString("summary")
        val fields = item.modelFields().getJSONArray("items").getJSONObject(0).getJSONObject("fields")
        val preview = payload.getJSONObject("after")
        assertEquals(expected,schedule(preview))
        assertEquals(expected,schedule(fields))
        changes.forEach { assertTrue(summary,it in summary) }
        assertEquals(schedule(payload.getJSONObject("before")),schedule(requireNotNull(writes.current(row))))
        val saved = choose(listOf(row)).single()
        val record = requireNotNull(writes.current(saved))
        assertEquals(expected,schedule(record))
        assertEquals(expected,schedule(JSONObject(saved.payload).getJSONObject("saved")))
        for (key in listOf("startReminder","dueReminder","note","title"))
            assertEquals(key,preview.optString(key),record.optString(key))
        assertEquals(1,taskList().size)
    }

    @Test fun firstStartChangeCarriesDurationAcrossMidnight() = scenario {
        val id = timed()
        val row = pending("把取拍子开始时间改到20:00",edit(id,"startTime" to "20:00")).single()
        val sources = JSONObject(row.payload).getJSONObject("fieldOrigins")
        assertEquals("user",sources.getJSONObject("startTime").getString("source"))
        for (key in listOf("dueDate","dueTime"))
            assertEquals("default",sources.getJSONObject(key).getString("source"))
        verify(row,listOf(date,"20:00",next,"00:00"),"15:00 → 20:00","19:00 → 00:00","$date → $next")
    }

    @Test fun firstDeadlineChangeAlignsEarlierStartAndKeepsSilentStart() = scenario {
        val id = requireNotNull(tasks.saveRecord(null,TaskDetailsInput("取拍子","穿好再取",
            date,"15:00",date,"19:00",startReminder=false,dueReminder=true)))
        val row = pending("把取拍子截止时间改到14:30",edit(id,"dueTime" to "14:30")).single()
        verify(row,listOf(date,"14:30",date,"14:30"),"15:00 → 14:30","19:00 → 14:30")
        assertFalse(taskList().single().startReminder)
        assertTrue(taskList().single().dueReminder)
    }

    @Test fun dateOnlyShiftKeepsExistingDaySpan() = scenario {
        val id = requireNotNull(tasks.saveRecord(null,TaskDetailsInput("布展","",date,"",next,"")))
        val row = pending("把布展开始日期改到12月30日",edit(id,"startDate" to "2026-12-30")).single()
        verify(row,listOf("2026-12-30","","2026-12-31",""),"$next → 2026-12-31")
    }

    @Test fun nonConflictingChangeDoesNotMoveOtherEndpoint() = scenario {
        val row = pending("把取拍子开始时间改到16:00",edit(timed(),"startTime" to "16:00")).single()
        verify(row,listOf(date,"16:00",date,"19:00"),"15:00 → 16:00")
    }

    @Test fun explicitOvernightIntervalKeepsBothUserEndpoints() = scenario {
        val row = pending("把取拍子改到明晚23:00至后天01:00",edit(timed(),
            "startDate" to date,"startTime" to "23:00","dueDate" to next,"dueTime" to "01:00")).single()
        verify(row,listOf(date,"23:00",next,"01:00"),"15:00 → 23:00","19:00 → 01:00")
    }

    @Test fun explicitInvertedEndpointsRejectEntireFirstEdit() = scenario {
        val id = timed()
        val original = tasks.findActive(id)
        val turn = request("把取拍子改到20:00至17:00，备注晚场",edit(id,
            "startTime" to "20:00","dueTime" to "17:00","note" to "晚场"))
        assertTrue(writes.ofTurn(turn.conversationId,turn.id).isEmpty())
        assertTrue(interactions.pending(turn.conversationId).isEmpty())
        assertTrue(turns.messages(turn.conversationId).first().any {
            it.role=="tool" && "开始晚于截止" in it.payload.orEmpty()
        })
        assertEquals(original,tasks.findActive(id))
    }

    @Test fun explicitlyInvertedDatesCannotBeReordered() = scenario {
        reject("把取拍子改为28日开始，27日截止",edit(timed(),"startDate" to next,"dueDate" to date))
    }

    @Test fun boundDraftReadsAlignedTimeAndAmendsSameRecord() = scenario {
        val id = timed()
        val row = pending("把取拍子开始时间改到20:00",edit(id,"startTime" to "20:00")).single()
        val cid = row.conversationId
        val card = interactions.pending(cid).single()
        val text = "调整一下这件事的开始时间为21:00，并把备注改为晚场"
        val turn = ConversationIntake(turns,writes).start(text,cid,"test","https://example.invalid",
            legacyV2Params("fixture",65536L,"full"))
        val target = JSONObject(requireNotNull(turn.params)).getJSONObject("draftTarget")
        assertEquals(card.id,target.getLong("id"))
        assertEquals(card.revision,target.getInt("revision"))
        val model = Model { _,history,schema ->
            assertTrue("00:00" in history.toString())
            assertEquals("update_draft",schema.getJSONObject(0).getJSONObject("function").getString("name"))
            val patch = JSONObject().put("startTime","21:00").put("note","晚场")
            val change = call("update_draft","id" to card.id,"revision" to card.revision,"patch" to patch)
            Completion.Success("",listOf(change),"tool_calls")
        }
        assertEquals("terminal",TurnLoop(turns,tools,model,writes,clock).run(cid,turn.id).status)
        val draft = writes.pendingDrafts(cid).single()
        assertEquals(card.revision+1,draft.card.revision)
        assertEquals(card.messageId,draft.card.messageId)
        assertEquals(row.id,draft.rows.single().id)
        verify(draft.rows.single(),listOf(date,"21:00",next,"00:00"),"15:00 → 21:00","晚场")
        assertEquals("晚场",tasks.findActive(id)!!.note)
    }
}
