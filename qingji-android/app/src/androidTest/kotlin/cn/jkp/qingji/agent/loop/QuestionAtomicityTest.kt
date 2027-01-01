package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 拒绝工具调用不能提前回答原问题。强制重读文件，避免只验证进程内的问卡状态。 */
class QuestionAtomicityTest : ConversationLoopFixture() {
    private suspend fun ask(cid: String? = null, question: String = "几点去拿拍子？") =
        respond(input("再问我一下",cid),calls(call("ask_user","question" to question)))

    private suspend fun rejected(turn: SessionTurn, vararg tools: ToolCall) {
        respond(turn,calls(*tools),say("请再核对。")) { n,history,_ ->
            if (n==1) assertTrue(lastResult(history).has("error"))
        }
        db.sessions.store.trimCache()
        assertTrue(rows(turn).isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun staleUpdateKeepsQuestionAndProposalAvailableForCorrection() = scenario {
        val draft = posted(input("明天拿拍子"),task("拿拍子","startDate" to "2026-12-27"))
        val original = card(draft)
        val question = ask(draft.conversationId)
        val before = card(question)
        val patchFields = JSONObject().put("startTime","15:00")
        val wrong = patch(draft,patchFields,0,"responseTo" to link(before))
        rejected(input("下午三点",draft.conversationId),wrong.copy(
            arguments=JSONObject(wrong.arguments).put("revision",original.revision+1).toString()))
        assertEquals(before,card(question))
        assertEquals(original,card(draft))
        val fix = input("还是下午三点",draft.conversationId)
        respond(fix,calls(patch(draft,patchFields,0,"responseTo" to link(before))))
        db.sessions.store.trimCache()
        assertEquals(source(fix),card(question).responseMessageId)
        assertEquals(DecisionStatus.Answered,card(question).decisionStatus)
        assertEquals(original.revision+1,card(draft).revision)
        assertEquals("15:00",fields(draft).getString("startTime"))
    }

    @Test fun invalidNewQuestionDoesNotSupersedeThePreviousOne() = scenario {
        val question = ask()
        val before = card(question)
        rejected(input("换个问题",question.conversationId),call("ask_user","question" to "请选",
            "options" to JSONArray(listOf("只有一项")),"responseTo" to link(before,"superseded")))
        assertEquals(before,card(question))
    }

    @Test fun rejectedProposalBatchLeavesQuestionPending() = scenario {
        val question = ask()
        val before = card(question)
        rejected(input("两件一起记",question.conversationId),
            task("拿拍子","responseTo" to link(before)),
            task("买球","startDate" to "2026-12-28","dueDate" to "2026-12-27"))
        assertEquals(before,card(question))
    }

    @Test fun rejectedReadDoesNotConsumeAnswer() = scenario {
        val question = ask()
        val before = card(question)
        rejected(input("算一下",question.conversationId),call("calculate_time","messageId" to 999999,
            "responseTo" to link(before)))
        assertEquals(before,card(question))
        rejected(input("查两个列表",question.conversationId),call("query_tasks","responseTo" to link(before)),
            call("query_tasks","date_field" to "invalid"))
        assertEquals(before,card(question))
    }

    @Test fun skipBetweenReadAndCheckpointWinsWithoutClaimingALink() = scenario {
        val question = ask()
        val before = card(question)
        val turn = input("三点",question.conversationId)
        val reply = calls(call("resolve_question").copy(arguments=link(before).toString()))
        val batch = mutableListOf(reply.message())
        val dispatch = ToolDispatch(turns,tools,TurnContext(turns,turn),null,null,null)
        assertNull(dispatch.perform(turn,reply,batch,setOf("resolve_question"),null,false,1000L))
        assertEquals(before,card(question))
        interactions.questions.skip(before)
        turns.checkpoint(turn,"running",batch)
        db.sessions.store.trimCache()
        val receipt = messages(turn).single { it.role=="tool" }
        assertEquals("stale_question",JSONObject(JSONObject(receipt.payload!!).getString("content")).getString("code"))
        assertEquals(DecisionStatus.Skipped,card(question).decisionStatus)
        assertNotEquals(source(turn),card(question).responseMessageId)
    }

    @Test fun fractionalStringAndOverflowingIdentifiersAreNeverRounded() = scenario {
        val question = ask()
        val before = card(question)
        for ((key,value) in listOf(
            "interactionId" to before.id + 0.9, "interactionId" to before.id.toString(),
            "revision" to before.revision + 0.1, "revision" to before.revision.toString(),
            "revision" to before.revision + 4294967296L,
        )) {
            val bad = link(before).put(key,value)
            rejected(input("稍后再说",question.conversationId),call("resolve_question").copy(arguments=bad.toString()))
            assertEquals(before,card(question))
            rejected(input("查一下",question.conversationId),call("query_tasks","responseTo" to bad))
            assertEquals(before,card(question))
        }
    }

    @Test fun oneInputCannotResolveAnotherQuestionThroughASecondToolRound() = scenario {
        val first = ask()
        val second = ask(first.conversationId,"几点提醒？")
        val before = card(second)
        val reply = input("三点",first.conversationId)
        val answer = link(card(first))
        respond(reply,calls(call("resolve_question").copy(arguments=answer.toString())),
            calls(call("query_tasks","responseTo" to link(before))),say("还需要确认提醒时间。")) { n,history,_ ->
            if (n==1) assertEquals("linked",lastResult(history).getString("status"))
            if (n==2) assertTrue(lastResult(history).has("error"))
        }
        db.sessions.store.trimCache()
        assertEquals(source(reply),card(first).responseMessageId)
        assertEquals(before,card(second))
    }

    @Test fun sameAssociationIsIdempotentAcrossReadAndProposal() = scenario {
        val question = ask()
        val answer = link(card(question))
        val reply = input("明天下午三点去",question.conversationId)
        respond(reply,calls(call("query_tasks","responseTo" to answer)),
            calls(task("拿拍子","startDate" to "2026-12-27","startTime" to "15:00","responseTo" to answer)))
        db.sessions.store.trimCache()
        assertEquals(source(reply),card(question).responseMessageId)
        assertNotNull(card(question).responseKey)
        assertEquals(1,rows(reply).size)
        assertTrue(taskList().isEmpty())
    }
}
