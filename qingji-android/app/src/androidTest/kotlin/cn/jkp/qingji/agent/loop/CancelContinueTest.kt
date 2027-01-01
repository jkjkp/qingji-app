package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 模型只供给结构化动作。验证实际会话协议、取消回执、未提交卡片和本机授权。 */
class CancelContinueTest : ConversationLoopFixture() {
    private suspend fun coffee() = posted(input("下午买咖啡，25 块。"),entry("25","title" to "咖啡"))

    private fun cancel(card: SessionInteraction, resume: Any? = true) = call("cancel_proposal",
        "interactionId" to card.id,"revision" to card.revision).let { call ->
        call.copy(arguments=JSONObject(call.arguments).put("continueAfter",resume).toString())
    }

    private suspend fun change(turn: SessionTurn, action: ToolCall) =
        writes.changeProposal(turn,action.input(),action.objectArgs(),calls(action).message())

    private fun closed(history: JSONArray, id: String) {
        val last = history.length()-1
        val declaration = history.getJSONObject(last-1)
        assertEquals("assistant",declaration.getString("role"))
        assertEquals(id,declaration.getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        assertEquals("tool",history.getJSONObject(last).getString("role"))
        assertEquals(id,history.getJSONObject(last).getString("tool_call_id"))
        val receipt = lastResult(history)
        assertEquals("cancelled",receipt.getString("status"))
        assertEquals(false,receipt.opt("saved"))
        assertEquals(true,receipt.opt("continueAfter"))
    }

    @Test fun cancelThenTaskUsesOneInputAndNeverAutomaticallyCommits() = scenario {
        val old = coffee()
        val before = card(old)
        strict = false
        val turn = input("别记账了，提醒我下午三点买咖啡。",old.conversationId)
        val id = source(turn)
        assertTrue(JSONObject(turn.params!!).getBoolean("autoEligible"))
        val stop = cancel(before)
        val replacement = task("买咖啡","startDate" to "2026-12-26","startTime" to "15:00",
            "startReminder" to true,"explicit" to true,"fieldOrigins" to
                origins(id,"title","startDate","startTime","startReminder"))
        val next = respond(turn,calls(stop),calls(replacement)) { n,h,_ ->
            if (n==1) closed(h,stop.id)
        }
        assertTrue(next.detachedDraft)
        db.sessions.store.trimCache()
        assertEquals(DecisionStatus.Cancelled,card(old).decisionStatus)
        assertEquals(id,card(old).responseMessageId)
        assertEquals("cancelled",rows(old).single().status)
        assertEquals(listOf(card(next)),interactions.pending(old.conversationId))
        assertEquals("placed",rows(next).single().status)
        assertEquals("15:00",fields(next).getString("startTime"))
        val rows = messages(next)
        assertEquals(1,rows.count { it.role=="user" })
        assertEquals(1,rows.count { it.role=="tool" && it.toolCallId==stop.id })
        val feedback = rows.single { it.kind=="execution_result" }
        assertEquals(before.messageId,feedback.replyToMessageId)
        assertEquals(before.id,feedback.interactionId)
        assertTrue(feedback.content.orEmpty().contains("取消"))
        val ownerId = card(next).messageId
        val owner = rows.single { it.id==ownerId }
        assertNull(owner.replyToMessageId)
        assertTrue(entries().isEmpty() && taskList().isEmpty())
    }

    @Test fun checkpointCanReopenWithoutRepeatingCancellationOrLosingRemainingRequest() = scenario {
        val old = coffee()
        val next = input("不记账了，帮我看看待办",old.conversationId)
        val action = cancel(card(old))
        val running = change(next,action)
        assertEquals("running",running.status)
        db.sessions.store.trimCache()
        val resumed = turns.turn(old.conversationId,running.id)
        assertEquals(running,resumed)
        val done = respond(resumed,say("还想核实什么？")) { _,history,_ -> closed(history,action.id) }
        assertEquals("terminal",done.status)
        assertEquals(1,messages(old).count { it.kind=="draft_receipt" })
        assertEquals(1,messages(done).count { it.kind=="execution_result" })
        assertNull(messages(done).last().replyToMessageId)
    }

    @Test fun invalidTypeOrExpiredRevisionHasNoEffectOnEitherTurn() = scenario {
        val old = coffee()
        val before = card(old)
        val next = input("不记账了",old.conversationId)
        val invalid = listOf("true","false",1,0,JSONObject.NULL,JSONObject(),JSONArray()).map { cancel(before,it) } +
            cancel(before.copy(revision=before.revision+1))
        for (action in invalid) {
            assertTrue(runCatching { change(next,action) }.exceptionOrNull() is IllegalArgumentException)
            db.sessions.store.trimCache()
            assertEquals(before,card(old))
            assertEquals("placed",rows(old).single().status)
            assertEquals(next,turns.turn(old.conversationId,next.id))
            assertEquals(1,messages(next).size)
        }
    }

    @Test fun oneInputCannotCascadeCancellationOntoAnotherPendingCard() = scenario {
        val old = coffee()
        val other = posted(input("再添一个待办",old.conversationId),task("取球拍"))
        val untouched = card(other)
        val next = input("别记咖啡了",old.conversationId)
        val running = change(next,cancel(card(old)))
        for (resume in listOf(true,false,null)) {
            assertTrue(runCatching { change(running,cancel(untouched,resume)) }.exceptionOrNull() is IllegalArgumentException)
        }
        db.sessions.store.trimCache()
        assertEquals(untouched,card(other))
        assertEquals("placed",rows(other).single().status)
        assertEquals(1,messages(next).count { it.kind=="execution_result" })
    }

    @Test fun plainOrExplicitFalseCancellationStillEndsTheTurn() = scenario {
        for (resume in listOf(false,null)) {
            val old = coffee()
            val next = input("取消",old.conversationId)
            val done = respond(next,calls(cancel(card(old),resume)))
            assertEquals("terminal",done.status)
            assertEquals(DecisionStatus.Cancelled,card(old).decisionStatus)
            assertEquals("assistant",messages(done).last().role)
            assertEquals(card(old).messageId,messages(done).last().replyToMessageId)
        }
    }

    @Test fun linkedQuestionIsResolvedWithTheCancellationAndNoExtraAssistantProtocol() = scenario {
        val old = coffee()
        val q = respond(input("我再想想",old.conversationId),calls(call("ask_user","question" to "还记账吗？")))
        val turn = input("别记了，改成待办",old.conversationId)
        val stop = cancel(card(old))
        val linked = stop.copy(arguments=JSONObject(stop.arguments).put("responseTo",link(card(q),"skipped")).toString())
        respond(turn,calls(linked),calls(task("买咖啡"))) { n,history,_ -> if (n==1) closed(history,stop.id) }
        assertEquals(DecisionStatus.Skipped,card(q).decisionStatus)
        assertEquals(source(turn),card(q).responseMessageId)
        assertEquals(DecisionStatus.Cancelled,card(old).decisionStatus)
        assertEquals("placed",rows(turn).single().status)
    }
}
