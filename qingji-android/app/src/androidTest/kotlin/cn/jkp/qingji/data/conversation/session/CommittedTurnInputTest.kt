package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.loop.TurnContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 精确停在业务提交与本机回执已落盘、尚未生成最后说明的边界。 */
class CommittedTurnInputTest : ProposalFixture() {
    private suspend fun request(turn: SessionTurn): JSONArray {
        db.sessions.store.trimCache()
        return requireNotNull(TurnContext(turns,turn).request(JSONArray()))
    }

    private fun metadata(history: JSONArray) = JSONObject(history.getJSONObject(0).getString("content"))
    private fun userLines(history: JSONArray) = (1 until history.length()).map { history.getJSONObject(it) }
        .filter { it.opt("role")=="user" }.map { it.getString("content") }

    private suspend fun verifyNext(running: SessionTurn, original: SessionInteraction, committed: Boolean) {
        assertEquals("running",running.status)
        assertFalse(running.detachedDraft)
        val expected = if (committed) listOf("取拍子") else emptyList()
        val status = if (committed) "done" else "cancelled"
        val proposal = rows(original).single()
        assertEquals(status,proposal.status)
        assertEquals(expected,saved())
        val receipt = events(original).single { it.kind=="draft_receipt" }
        val newText = "今天花了多少钱？"
        val next = input(newText,running.conversationId)
        val history = request(next)
        assertEquals("已处理的原话不能成为新指令",listOf(newText),userLines(history))
        val context = metadata(history)
        val inputs = context.getJSONArray("currentInputs")
        assertEquals(1,inputs.length())
        assertEquals(source(next),inputs.getJSONObject(0).getLong("messageId"))
        val subjects = context.getJSONArray("recentSubjects")
        val fact = (0 until subjects.length()).map { subjects.getJSONObject(it) }
            .single { it.getLong("proposalId")==proposal.id }
        assertEquals(original.id,fact.getLong("interactionId"))
        assertEquals(original.messageId,fact.getLong("messageId"))
        assertEquals(status,fact.getString("status"))
        assertEquals(committed,fact.getBoolean("saved"))
        val previous = turns.turn(running.conversationId,running.id)
        assertEquals("terminal",previous.status)
        assertFalse(JSONObject(previous.params!!).has("mergedInto"))
        assertEquals(receipt,events(original).single { it.kind=="draft_receipt" })
        assertEquals(proposal,rows(original).single())
        assertEquals(expected,saved())
    }

    @Test fun automaticCommitAwaitingFinalTextIsHistoryOnly() = scenario {
        val turn = input("新增取拍子")
        val action = task(turn,"取拍子")
        val calls = listOf(action)
        val messages = batch(action)
        val approval = requireNotNull(writer.automaticCandidate(turn,calls,messages))
        val running = requireNotNull(writer.place(turn,calls,messages,autoReview=approval))
        val card = cards.byTurn(turn.conversationId,turn.id).single()
        verifyNext(running,card,true)
    }

    @Test fun manualCommitAfterReopeningOlderCardDoesNotReplayItsInput() = scenario {
        val card = proposed("取拍子")
        val later = input("我考虑一下",card.conversationId)
        turns.checkpoint(later,"terminal")
        val running = writer.resolve(card.conversationId,requireNotNull(card.batchId),setOf(rows(card).single().id))
        verifyNext(running,card,true)
    }

    @Test fun explicitlyCancelledActionCannotReturnInTheNextRequest() = scenario {
        val card = proposed("取拍子")
        val running = writer.resolve(card.conversationId,requireNotNull(card.batchId),emptySet())
        verifyNext(running,card,false)
    }

    @Test fun genuinelyUnprocessedLinesStillMergeInOrder() = scenario {
        val first = input("明天去取拍子")
        val second = input("下午三点后",first.conversationId)
        val third = input("晚饭时间提醒",first.conversationId)
        val history = request(third)
        assertEquals(listOf("明天去取拍子","下午三点后","晚饭时间提醒"),userLines(history))
        val inputs = metadata(history).getJSONArray("currentInputs")
        assertEquals(listOf(source(first),source(second),source(third)),
            (0 until inputs.length()).map { inputs.getJSONObject(it).getLong("messageId") })
        assertTrue(saved().isEmpty())
    }

    @Test fun cancelThenContinueMergesOnlyTheStillRunningReplacementRequest() = scenario {
        val old = proposed("取拍子")
        val replacement = input("取消取拍子，改记买咖啡",old.conversationId)
        val args = identity(old).put("continueAfter",true)
        val running = revise(replacement,args,"cancel_proposal")
        assertEquals("running",running.status)
        val next = input("下午三点",old.conversationId)
        val history = request(next)
        assertEquals(listOf("取消取拍子，改记买咖啡","下午三点"),userLines(history))
        val subjects = metadata(history).getJSONArray("recentSubjects")
        val cancelled = (0 until subjects.length()).map { subjects.getJSONObject(it) }
            .single { it.getLong("interactionId")==old.id }
        assertEquals("cancelled",cancelled.getString("status"))
        assertFalse(cancelled.getBoolean("saved"))
        assertTrue(runCatching { revise(next,args,"cancel_proposal") }.isFailure)
        assertEquals(1,events(old).count { it.kind=="draft_receipt" })
        assertFalse(JSONObject(next.params!!).getBoolean("autoEligible"))
        assertTrue(saved().isEmpty())
    }
}
