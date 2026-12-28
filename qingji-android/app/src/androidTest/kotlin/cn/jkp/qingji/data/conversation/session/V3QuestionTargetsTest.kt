package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.loop.input
import cn.jkp.qingji.agent.loop.message
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.QuestionTarget
import cn.jkp.qingji.data.conversation.presentQuestion
import cn.jkp.qingji.data.conversation.resolveQuestion
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V3QuestionTargetsTest : V2DraftFixture() {
    private fun config(version: Int = 3) = JSONObject(params).put("draftProtocol", version)
        .put("clientMessageId", UUID.randomUUID().toString()).put("zone", "Asia/Shanghai").toString()

    private suspend fun batch() = place(start("取书和还伞", config = config()), call("取书"), call("还伞"))

    private suspend fun ask(turn: SessionTurn, card: SessionInteraction, rev: Int = card.revision,
                            firstId: Long? = null, secondCard: SessionInteraction = card,
                            both: Boolean = true): SessionInteraction {
        val first = QuestionTarget(card.id, rev, firstId ?: rows(card).first().id).json()
        val second = QuestionTarget(secondCard.id, secondCard.revision, rows(secondCard).last().id).json()
        fun option(id: String, title: String, vararg refs: JSONObject) = JSONObject().put("id", id)
            .put("label", title).put("value", id).put("targets", JSONArray(refs.toList()))
        val options = JSONArray(listOf(option("a","取书",first), option("b","还伞",second)))
        if (both) options.put(option("ab","两项都改",first,second))
        val args = JSONObject().put("question","需要调整哪项？").put("options",options)
        val call = ToolCall("which", "ask_user", args.toString())
        turns.presentQuestion(turn, call.input(), Completion.Success("", listOf(call), "tool_calls").message())
        return cards.byTurn(turn.conversationId,turn.id).single()
    }

    private suspend fun turn(card: SessionInteraction) = start("那个晚一天", card.conversationId, config())

    @Test fun multipleSelectionsBindRealBatchItemsAndConveyNoPermission() = scenario {
        val p = batch()
        val question = ask(turn(p), p)
        val before = rows(p)
        db.sessions.store.trimCache()
        coordinator.answerQuestion(question, "ab", "m", "e", config())
        val response = JSONObject(current(question).response!!)
        val refs = response.getJSONArray("targets")
        assertEquals(2, refs.length())
        assertEquals(refs.toString(), JSONObject(events(p).last().payload!!).getJSONArray("targets").toString())
        before.forEachIndexed { index, row ->
            val ref = refs.getJSONObject(index)
            assertEquals(p.id, ref.getLong("interactionId"))
            assertEquals(p.revision, ref.getInt("revision"))
            assertEquals(row.id, ref.getLong("proposalId"))
        }
        assertEquals(before, rows(p))
        assertEquals(p, current(p))
        assertTrue(saved().isEmpty())
    }

    @Test fun staleOrForeignCandidateIsRejectedBeforePresentation() = scenario {
        val p = batch()
        val other = newDraft("第三项", p.conversationId, config())
        val turn = turn(p)
        rejected { ask(turn, p, rev = p.revision + 1) }
        rejected { ask(turn, p, firstId = rows(other).single().id) }
        assertTrue(cards.byTurn(turn.conversationId,turn.id).isEmpty())
        val unrelated = start("另一段对话", config = config())
        rejected { ask(unrelated, p) }
        assertTrue(cards.byTurn(unrelated.conversationId,unrelated.id).isEmpty())
    }

    @Test fun interveningEditInvalidatesTheOlderOptionAndKeepsManualInputAvailable() = scenario {
        val p = batch()
        val question = ask(turn(p), p)
        proposals.revise(p, rows(p).first(), mapOf("title" to "取报纸"))
        val before = events(p)
        rejected { coordinator.answerQuestion(question, "a", "m", "e", config()) }
        assertEquals(before, events(p))
        val free = start("我说的是还伞", p.conversationId, config())
        turns.resolveQuestion(free, question.id, question.revision, "answered")
        assertEquals("answered", current(question).decisionStatus)
        assertFalse(JSONObject(current(question).response!!).has("targets"))
        assertTrue(saved().isEmpty())
    }

    @Test fun separateCardsCanBeAlternativesButOneOptionCannotCombineThem() = scenario {
        val p = batch()
        val other = newDraft("还伞", p.conversationId, config())
        val turn = turn(p)
        rejected { ask(turn, p, secondCard=other) }
        assertTrue(cards.byTurn(turn.conversationId,turn.id).isEmpty())
        val q = ask(turn, p, secondCard=other, both=false)
        coordinator.answerQuestion(q, "b", "m", "e", config())
        val ref = JSONObject(current(q).response!!).getJSONArray("targets").getJSONObject(0)
        assertEquals(other.id, ref.getLong("interactionId"))
        assertEquals(p, current(p))
        assertEquals(other, current(other))
        assertTrue(saved().isEmpty())
    }

    @Test fun futureProtocolCannotBorrowPendingQuestion() = scenario {
        val p = batch()
        val q = ask(turn(p),p)
        rejected { coordinator.answerQuestion(q, "a", "m", "e", config(4)) }
        assertEquals(q, current(q))
        assertTrue(turns.pending().isEmpty())
    }
}
