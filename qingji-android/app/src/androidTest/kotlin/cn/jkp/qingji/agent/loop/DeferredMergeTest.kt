package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.recoverCaptures
import cn.jkp.qingji.data.conversation.bindModel
import cn.jkp.qingji.data.conversation.fieldEvidence
import cn.jkp.qingji.data.conversation.presentQuestion
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 三条原话各自持久化，最后一条负责恢复。未处理完之前，其他回合不能只读到前半句。 */
class DeferredMergeTest : ConversationLoopFixture() {
    private val lines = listOf("明天取羽毛球拍", "三点穿好", "不要安排提醒")
    private val unrelated = "写一段散步日记"
    private data class Pending(val last: SessionTurn, val ids: List<Long>)

    private suspend fun defer(turn: SessionTurn): SessionTurn {
        val offline = TurnLoop(turns,tools,Model { _,_,_ -> error("离线不能请求模型") },writes,clock,offline=true)
        return offline.run(turn.conversationId,turn.id).also { assertNotNull(it.deferredCaptureId) }
    }

    private suspend fun pending(): Pending {
        val first = input(lines.first())
        val second = input(lines[1],first.conversationId)
        val last = defer(input(lines.last(),first.conversationId))
        val ids = listOf(source(first),source(second),source(last))
        db.sessions.store.trimCache()
        return Pending(last,ids)
    }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    private fun JSONArray.ids() = objects().map { it.getLong("messageId") }
    private suspend fun direct(memory: TurnContext,id: Long) =
        memory.tools.prepare(call(GET_HISTORY,"messageId" to id)).run()

    @Test fun newModelRequestCannotSeePartOfAQueuedCorrection() = scenario {
        val queue = pending()
        val next = input(unrelated,queue.last.conversationId)
        val id = source(next)
        respond(next,say("可以说说散步的感受。")) { _,h,_ ->
            assertEquals(listOf(id),metadata(h).getJSONArray("currentInputs").ids())
            assertTrue(metadata(h).getJSONArray("history").ids().intersect(queue.ids.toSet()).isEmpty())
            for (text in lines) assertFalse(h.toString().contains(text))
        }
        assertEquals(queue.last.captureId,turns.queue().first().single().id)
        assertTrue(taskList().isEmpty())
    }

    @Test fun directLookupAndSearchCannotBypassDeferredGroup() = scenario {
        val queue = pending()
        val next = input(unrelated,queue.last.conversationId)
        val memory = TurnContext(turns,next)
        for (id in queue.ids) assertEquals("history_unavailable",direct(memory,id).optString("error"))
        val found = memory.tools.prepare(call(SEARCH_HISTORY,"query" to "羽毛球拍")).run()
        assertEquals(0,found.getJSONArray("items").length())
        assertNotNull(memory.request(JSONArray()))
        assertEquals(setOf(source(next)),memory.visibleUserIds)
    }

    @Test fun unpublishedQuestionCannotClaimAnInterruptedLineAsItsBasis() = scenario {
        val queue = pending()
        val next = input(unrelated,queue.last.conversationId)
        val reply = calls(call("ask_user","question" to "几点去取？",
            "basisMessageIds" to JSONArray(listOf(queue.ids.first()))))
        val failure = runCatching { turns.presentQuestion(next,reply.calls.single().input(),reply.message()) }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        assertTrue(interactions.byTurn(next.conversationId,next.id).isEmpty())
        assertEquals(next,turns.turn(next.conversationId,next.id))
    }

    @Test fun fieldOriginsCannotPointToAnUnprocessedLine() = scenario {
        val queue = pending()
        val next = input(unrelated,queue.last.conversationId)
        val current = messages(next).single()
        turns.inspectSession(next.conversationId) { state ->
            for (id in queue.ids) {
                val args = JSONObject().put("fieldOrigins",origins(id,"title"))
                assertTrue(runCatching { state.fieldEvidence(args,current,setOf("title")) }
                    .exceptionOrNull() is IllegalArgumentException)
            }
        }
    }

    @Test fun queuedButtonSelectionIsNotRevealedByTheOriginalQuestion() = scenario {
        val first = input("明天要出门")
        val cid = first.conversationId
        respond(first,calls(call("ask_user","question" to "几点提醒？","options" to JSONArray(listOf("七点","八点")))))
        val question = card(first)
        val selected = interactions.questions.answer(question,"option_2","fixture",first.endpoint,config())
        val paused = defer(input("改成不提醒",cid))
        db.sessions.store.trimCache()
        val next = input(unrelated,cid)
        val history = TurnContext(turns,next)
        val packet = requireNotNull(history.request(JSONArray()))
        for (wire in listOf(packet.toString(),direct(history,question.messageId).toString())) {
            assertFalse(wire.contains("option_selected"))
        }
        respond(next,say("收到。"))
        val own = turns.bindModel(paused,paused.model,paused.endpoint,JSONObject(paused.params!!))
        val ownContext = metadata(requireNotNull(TurnContext(turns,own).request(JSONArray())))
        assertEquals(listOf(source(selected),source(paused)),ownContext.getJSONArray("currentInputs").ids())
        val fact = ownContext.getJSONArray("recentQuestions").objects().single()
        assertEquals("option_2",fact.getJSONObject("response").getString("option_id"))
    }

    @Test fun ownRecoveryCanUseAllOriginalsButNeverASecondPendingGroup() = scenario {
        val queue = pending()
        val cid = queue.last.conversationId
        val other = input("周日记得取快递",cid)
        val otherId = source(other)
        val otherEnd = defer(input("改成周一",cid))
        val otherEndId = source(otherEnd)
        db.sessions.store.trimCache()
        val restored = mutableListOf<Long>()
        recoverCaptures(turns) { old ->
            val turn = turns.bindModel(old,"new-model",old.endpoint,JSONObject(old.params!!))
            restored += turn.id
            if (turn.id==queue.last.id) {
                val memory = TurnContext(turns,turn)
                assertEquals("history_unavailable",direct(memory,otherId).optString("error"))
                respond(turn,calls(call("ask_user","question" to "取拍子需要记录地点吗？",
                    "basisMessageIds" to JSONArray(queue.ids)))) { _,h,_ ->
                    assertEquals(queue.ids,metadata(h).getJSONArray("currentInputs").ids())
                    assertEquals(lines,h.objects().drop(1).map { it.getString("content") })
                    assertFalse(h.toString().contains("取快递"))
                }
                db.sessions.store.trimCache()
                val next = input(unrelated,cid)
                val history = TurnContext(turns,next)
                val packet = metadata(requireNotNull(history.request(JSONArray())))
                val fact = packet.getJSONArray("recentQuestions").objects().single()
                assertEquals(queue.ids, List(queue.ids.size) { fact.getJSONArray("basisMessageIds").getLong(it) })
                assertTrue(history.visibleUserIds.containsAll(queue.ids))
                assertTrue(otherId !in history.visibleUserIds && otherEndId !in history.visibleUserIds)
                assertTrue(direct(history,queue.ids.first()).getJSONArray("items").ids().containsAll(queue.ids))
                respond(next,say("可以聊聊今天的散步。"))
            } else {
                assertEquals(otherEnd.id,turn.id)
                respond(turn,say("收到。")) { _,h,_ ->
                    assertEquals(listOf(otherId,otherEndId),metadata(h).getJSONArray("currentInputs").ids())
                    assertFalse(h.toString().contains(unrelated))
                }
            }
        }
        assertEquals(listOf(queue.last.id,otherEnd.id),restored)
        assertTrue(turns.queue().first().isEmpty())
        assertTrue(taskList().isEmpty())
    }
}
