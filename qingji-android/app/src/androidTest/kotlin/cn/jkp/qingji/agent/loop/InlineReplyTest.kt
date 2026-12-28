package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.ConversationIntake
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.askTool
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.V2DraftFixture
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class InlineReplyTest : V2DraftFixture() {
    private suspend fun send(card: SessionInteraction, text: String) =
        ConversationIntake(turns,proposals).start(text,card.conversationId,"test","https://example.invalid",params)

    @Test fun noManagerInstructionsAfterCorrectionOrTopicSwitch() = scenario {
        val a = newDraft("取拍子")
        for (text in listOf("备注改为带收据","？","你看着来","先放着","继续取拍子")) {
            send(a,text)
            val (user,reply) = events(a).takeLast(2)
            assertEquals(text,user.content)
            assertEquals(a.messageId,user.replyToMessageId)
            assertEquals(a.id,reply.interactionId)
            assertFalse(reply.content.orEmpty(),Regex("草稿|顶部|暂存|管理面板").containsMatchIn(reply.content.orEmpty()))
        }
        assertEquals(a.messageId,current(a).messageId)
        assertEquals("带收据",fields(a).getString("note"))
        assertTrue(saved().isEmpty())
    }

    @Test fun nameResumesAnOlderQuestionWithoutASeparateCommand() = scenario {
        val a=newDraft("取拍子")
        val b=newDraft("记得带水",a.conversationId)
        val original=rows(b)
        send(b,"取拍子，备注改成先打电话")
        assertEquals("先打电话",fields(a).getString("note"))
        assertFalse(current(a).draftSuspended)
        assertTrue(current(b).draftSuspended)
        assertEquals(original,rows(b))
        assertEquals(a.messageId,events(a).last().replyToMessageId)
        assertTrue(saved().isEmpty())
    }

    @Test fun titleMentionCannotDropFirstField() = scenario {
        val a=newDraft("取拍子")
        send(a,"取拍子，标题改为拿球拍，备注改成带收据")
        assertEquals("拿球拍",fields(a).getString("title"))
        assertEquals("带收据",fields(a).getString("note"))
        assertEquals(a.messageId,events(a).last().replyToMessageId)
    }

    @Test fun onlyOneTargetCanBeCorrectedWithoutPickingAField() = scenario {
        val a=newDraft("寄快递")
        val turn = send(a,"不是让你写这个，我的意思是寄包裹的时候要保价")
        assertEquals(a.id,JSONObject(turn.params!!).getJSONObject("draftTarget").getLong("id"))
        assertEquals(a.messageId,events(a).last().replyToMessageId)
        assertEquals(a.id,events(a).last().interactionId)
        assertTrue(saved().isEmpty())
    }

    @Test fun numericReplyChoosesOnlyTheTargetOfTheMostRecentQuestion() = scenario {
        val a=newDraft("接人")
        val b=newDraft("接人",a.conversationId)
        send(b,"继续接人")
        assertTrue("序号" in events(a).last().content.orEmpty())
        db.sessions.store.trimCache()
        send(b,"第一条")
        assertFalse(current(a).draftSuspended)
        assertTrue(current(b).draftSuspended)
        assertEquals(a.messageId,events(a).takeLast(2).first().replyToMessageId)
        assertTrue(saved().isEmpty())
    }

    @Test fun cancellationDuringClarificationDoesNotCancelAnotherAction() = scenario {
        val a=newDraft("接人")
        val b=newDraft("接人",a.conversationId)
        send(b,"继续接人")
        val before=listOf(current(a),current(b))
        send(b,"取消")
        assertEquals(before,listOf(current(a),current(b)))
        assertTrue(saved().isEmpty())
    }

    @Test fun unrelatedNameInNoteIsNotAnInstructionToEditIt() = scenario {
        val a=newDraft("取拍子")
        val b=newDraft("去球馆",a.conversationId)
        val old=current(a)
        send(b,"备注改为取拍子")
        assertEquals("取拍子",fields(b).getString("note"))
        assertEquals(old,current(a))
        assertTrue(saved().isEmpty())
    }

    @Test fun newQuestionTakesPrecedenceOverOlderCard() = scenario {
        val old=newDraft("交资料")
        val other=start("一杯咖啡",old.conversationId)
        val ask=ToolCall("ask","ask_user","""{"question":"要记账还是添加待办？","options":["记账","添加待办"]}""")
        proposals.ask(other,ask.input(),Completion.Success("",listOf(ask),"tool_calls").message())
        val question=cards.byTurn(old.conversationId,other.id).single()
        val reply=send(old,"取消")
        assertEquals(other.id,reply.id)
        assertEquals("skipped",current(question).decisionStatus)
        assertEquals("pending",current(old).decisionStatus)
        assertEquals(question.messageId,events(old).last().replyToMessageId)
        assertTrue(saved().isEmpty())
    }

    private fun toolText(input:String, expected:String) = scenario {
        val turn=start("添加待办，拿拍子")
        val model=Model { _,_,_ -> Completion.Success(input,listOf(call("拿拍子")),"tool_calls") }
        val end=TurnLoop(turns,ToolRegistry(writeTools()+askTool()),model,proposals,clock)
            .run(turn.conversationId,turn.id)
        assertEquals("waiting_user",end.status)
        val card=cards.byTurn(turn.conversationId,turn.id).single()
        val owner=turns.messages(turn.conversationId).first().single { it.id==card.messageId }
        assertEquals("assistant",owner.role)
        assertEquals(expected,owner.content.orEmpty())
        assertEquals(1,JSONObject(owner.payload!!).getJSONArray("tool_calls").length())
        assertTrue(saved().isEmpty())
    }

    @Test fun verifiedQuestionSharesItsMessageWithControls() = toolText("要添加这条待办吗？","要添加这条待办吗？")
    @Test fun noPrematureSuccess() = toolText("已经替你保存了，要添加这条待办吗？","")
    @Test fun noMismatchedQuestion() = toolText("要删除这条待办吗？","")
}
