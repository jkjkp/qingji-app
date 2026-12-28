package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.domain.interaction.taskReminders
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2ReminderDialogTest : V2DraftFixture() {
    private val request = "明天去拿拍子，下午3点后，晚饭时间提醒"
    private val correction = "不是让你在备注中添加，提醒，是让你设置提醒"
    private val forbidden = Model { _,_,_ -> error("本机澄清不能靠模型猜测") }
    private val loop = TurnLoop(turns,ToolRegistry(writeTools()),forbidden,proposals,clock,forbidden)
    private val intake = ConversationIntake(turns,proposals)
    init { now = LocalDateTime.parse("2026-12-27T12:08").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }

    private suspend fun send(raw: String, cid: String? = null): SessionTurn {
        val turn = intake.start(raw,cid,"test","https://example.invalid",params)
        return if (turn.status=="running") loop.run(turn.conversationId,turn.id) else turn
    }
    private suspend fun last(cid: String) = turns.messages(cid).first().last().content.orEmpty()
    private suspend fun single(cid: String) = proposals.pendingDrafts(cid).single { !it.suspended }.card
    private suspend fun oldCard(note:String="晚饭时间提醒", config:String=params): SessionInteraction {
        val values=JSONObject().put("title","拿拍子").put("note",note)
            .put("startDate","2026-12-28").put("startTime","15:00")
        return place(start(request,config=config),ToolCall("original","propose_task",values.toString()))
    }
    private suspend fun checkClean(cid:String) {
        assertTrue(saved().isEmpty())
        assertTrue(proposals.pendingDrafts(cid).isEmpty())
        assertTrue(turns.queue().first().isEmpty())
    }
    private suspend fun verifyScheduled(cid:String, time:String) {
        val data=fields(single(cid))
        assertEquals("2026-12-28",data.getString("startDate"))
        assertEquals(time,data.getString("startTime"))
        assertTrue(data.getBoolean("startReminder"))
        assertTrue(data.optString("dueDate").isBlank())
        assertTrue(data.optString("dueTime").isBlank())
        assertTrue(data.optString("note").isBlank())
        assertFalse(data.optBoolean("explicit"))
        assertTrue(saved().isEmpty())
    }

    @Test fun photoStartsWithPlainQuestionAndNoInventedTime() = scenario {
        val cid=send(request).conversationId
        val text=last(cid)
        assertTrue(text,"晚饭" in text && "几点" in text && "15:00" in text && "拿拍子" in text)
        assertTrue(text,"开始" in text && "截止" in text)
        assertFalse(text,Regex("1[6789]:00|已添加|已设置|已保存").containsMatchIn(text))
        assertEquals(request,turns.messages(cid).first().first().content)
        checkClean(cid)
    }
    @Test fun clockAloneCannotChangeLowerBoundOrCreateDeadline() = scenario {
        val cid=send(request).conversationId
        val t=send("晚上六点",cid)
        assertEquals("waiting_user",t.status)
        val draft=fields(single(cid))
        assertEquals("15:00", draft.getString("startTime"))
        assertTrue(draft.optString("dueDate").isBlank())
        assertFalse(draft.getBoolean("startReminder"))
        assertEquals("2026-12-28T18:00",draft.taskReminders().items.single().at)
        assertTrue(saved().isEmpty())
    }
    @Test fun typedBoundaryAfterClockSurvivesRestart() = scenario {
        val cid=send(request).conversationId
        send("晚上六点",cid)
        db.sessions.store.trimCache()
        send("改为晚上六点开始提醒",cid)
        verifyScheduled(cid,"18:00")
    }
    @Test fun selectedDeadlinePreservesStartAndRequiresConfirmation() = scenario {
        val cid=send(request).conversationId
        send("晚上六点",cid)
        send("改为晚上六点截止提醒",cid)
        val data=fields(single(cid))
        assertEquals("15:00",data.getString("startTime"))
        assertEquals("18:00",data.getString("dueTime"))
        assertTrue(data.getBoolean("dueReminder"))
        assertTrue(data.optString("note").isBlank())
        assertTrue(saved().isEmpty())
    }
    @Test fun correctionAfterQuestionNeverAsksForAnItem() = scenario {
        val cid=send(request).conversationId
        send(correction,cid)
        val response=last(cid)
        assertTrue(response,"几点" in response && "晚饭" in response && "选择" !in response)
        checkClean(cid)
    }
    @Test fun oneAnswerWithTimeAndBoundaryWorksAfterMidnight() = scenario {
        val cid=send(request).conversationId
        now += 13*3600000L
        send("晚上6点开始并提醒我",cid)
        verifyScheduled(cid,"18:00")
    }
    @Test fun userCanDropReminderAndKeepLowerBound() = scenario {
        val cid=send(request).conversationId
        send("那就不用提醒了",cid)
        val data=fields(single(cid))
        assertEquals("15:00",data.getString("startTime"))
        assertFalse(data.getBoolean("startReminder"))
        assertTrue(data.optString("note").isBlank())
        assertTrue(saved().isEmpty())
    }
    @Test fun typoOrPastTimeCannotCreateItem() = scenario {
        val cid=send(request).conversationId
        send("25:60开始提醒",cid)
        checkClean(cid)
        send("今天上午九点截止并提醒",cid)
        checkClean(cid)
    }
    @Test fun oldPendingNoteIsCorrectedOnItsOwnCard() = scenario {
        val card=oldCard()
        val cid=card.conversationId
        send(correction,cid)
        val text=last(cid)
        assertTrue(text,"几点" in text && "项目" !in text)
        assertTrue(fields(card).optString("note").isBlank())
        assertTrue(JSONObject(rows(card).single().payload).has("pendingReminder"))
        rejected { proposals.resolve(cid,card.batchId!!,setOf(rows(card).single().id)) }
        db.sessions.store.trimCache()
        send("晚上六点",cid)
        assertEquals("15:00",fields(card).getString("startTime"))
        assertTrue(fields(card).optString("dueTime").isBlank())
        send("改成晚上六点开始提醒",cid)
        val updated = single(cid)
        assertEquals(card.messageId,updated.messageId)
        assertTrue(updated.revision > card.revision)
        assertFalse(JSONObject(rows(card).single().payload).has("pendingReminder"))
        verifyScheduled(cid,"18:00")
    }
    @Test fun oldProtocolNeverConfirmsAnUnansweredReminder() = scenario {
        val card=oldCard(config="{}")
        send(correction,card.conversationId)
        assertTrue(JSONObject(rows(card).single().payload).has("pendingReminder"))
        rejected { proposals.resolve(card.conversationId,card.batchId!!,setOf(rows(card).single().id)) }
        assertTrue(saved().isEmpty())
    }
    @Test fun unrelatedNoteIsNeverErased() = scenario {
        val card=oldCard("取件码 1234")
        send("晚饭时间提醒",card.conversationId)
        assertEquals("取件码 1234",fields(card).getString("note"))
        assertTrue("几点" in last(card.conversationId))
    }
    @Test fun noContextDoesNotGuessWhichItem() = scenario {
        val cid=send(correction).conversationId
        assertTrue("待办" in last(cid))
        checkClean(cid)
    }
    @Test fun historicalCardsDoNotCaptureReply() = scenario {
        val a=newDraft("带杯子")
        val b=newDraft("交报告",a.conversationId)
        val cid=a.conversationId
        send(request,cid)
        val before=rows(a)+rows(b)
        send("晚上6点开始提醒",cid)
        verifyScheduled(cid,"18:00")
        assertEquals(before,rows(a)+rows(b))
    }

    @Test fun legacyComplexCorrectionClosesOldCallOnceAndOnlyUpdatesOriginal() = scenario {
        val a=oldCard("东门",config="{}")
        val cid=a.conversationId
        val raw="不是约好了直接拿，麻烦把地点补充成东门前台"
        val next=intake.start(raw,cid,"test","https://example.invalid",params)
        val target=JSONObject(next.params!!).getJSONObject("draftTarget")
        assertEquals(a.id,target.getLong("id"))
        assertEquals(a.revision,target.getInt("revision"))
        assertTrue(turns.turn(cid,a.turnId!!).detachedDraft)
        assertFalse(current(a).blocking)
        assertEquals(1,events(a).count { it.toolCallId=="original" })
        val model=Model { _,history,tools ->
            assertEquals(1,tools.length())
            assertTrue(history.toString().contains(raw))
            val patch=JSONObject().put("id",a.id).put("revision",a.revision)
                .put("patch",JSONObject().put("note","东门前台"))
            Completion.Success("",listOf(ToolCall("update","update_draft",patch.toString())),"tool_calls")
        }
        TurnLoop(turns,ToolRegistry(writeTools()),model,proposals,clock).run(cid,next.id)
        assertEquals("东门前台",fields(a).getString("note"))
        assertEquals(a.messageId,single(cid).messageId)
        assertTrue(saved().isEmpty())
        proposals.resolve(cid,a.batchId!!,setOf(rows(a).single().id))
        assertEquals(1,events(a).count { it.toolCallId=="original" })
        assertEquals(listOf("拿拍子"),saved())
    }

    @Test fun unparsedSingleItemEditsNeverRequestSelection() = scenario {
        for (raw in listOf("改成下一次去学校的时候","标题改得更简明","提前到上完课的时候")) {
            val card=newDraft("交报告")
            val next=intake.start(raw,card.conversationId,"test","https://example.invalid",params)
            assertEquals(card.id,JSONObject(next.params!!).getJSONObject("draftTarget").getLong("id"))
            assertEquals(card,current(card))
            assertEquals(raw,events(card).last().content)
        }
    }

    @Test fun unclearBatchNeverExposesEditableTarget() = scenario {
        val a=place(start("两项"),call("拿拍子"),call("吃饭"))
        val before=rows(a)
        send(correction,a.conversationId)
        assertTrue(last(a.conversationId).contains("哪"))
        assertEquals(before,rows(a))
        assertTrue(saved().isEmpty())
    }

    @Test fun dateAloneDoesNotInventASecondEndpoint() = scenario {
        val cid=send("明天去拿拍子，晚饭时提醒我").conversationId
        send("就定在晚上7点开始提醒",cid)
        verifyScheduled(cid,"19:00")
    }

    @Test fun explicitClockAndUpperBoundRequireDifferentInstructions() = scenario {
        val t=send("明天去拿拍子，下午3点后，晚上6点提醒我")
        val cid=t.conversationId
        assertEquals("waiting_user",t.status)
        val card = single(cid)
        val before = fields(card)
        assertEquals("15:00",before.getString("startTime"))
        assertEquals("2026-12-28T18:00",before.taskReminders().items.single().at)
        assertTrue(before.optString("dueDate").isBlank())
        send("再加上晚上七点提醒我",cid)
        val changed = fields(single(cid))
        assertEquals("15:00",changed.getString("startTime"))
        assertTrue(changed.optString("dueDate").isBlank())
        assertEquals(listOf("2026-12-28T18:00","2026-12-28T19:00"),changed.taskReminders().items.map { it.at })
        assertTrue(saved().isEmpty())
    }

    @Test fun unrelatedManualEditsKeepTheReminderUnanswered() = scenario {
        val card=oldCard()
        val cid=card.conversationId
        send(correction,cid)
        proposals.revise(current(card),rows(card).single(),mapOf(
            "startTime" to "15:00","startReminder" to "true","note" to "东门"
        ))
        assertTrue(JSONObject(rows(card).single().payload).has("pendingReminder"))
        send("那就不用提醒了",cid)
        assertFalse(JSONObject(rows(card).single().payload).has("pendingReminder"))
        assertEquals("东门",fields(card).getString("note"))
        assertFalse(fields(card).getBoolean("startReminder"))
        assertTrue(saved().isEmpty())
    }

    @Test fun manuallyWrittenNotesAreNeverRemovedByGuessing() = scenario {
        val card=oldCard()
        proposals.revise(card,rows(card).single(),mapOf("note" to "晚饭时间提醒"))
        send(correction,card.conversationId)
        assertEquals("晚饭时间提醒",fields(card).getString("note"))
        assertTrue(JSONObject(rows(card).single().payload).has("pendingReminder"))
        assertTrue(saved().isEmpty())
    }
}
