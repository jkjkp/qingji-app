package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.loop.input
import cn.jkp.qingji.agent.loop.message
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.isInlineQuestion
import cn.jkp.qingji.data.conversation.presentQuestion
import cn.jkp.qingji.data.conversation.resolveQuestion
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QuestionFlowTest : DraftFixture() {
    private val details = """{"question":"想什么时候提醒？","options":[
        {"id":"dinner","label":"晚六点","value":"18:00"},
        {"id":"custom","label":"输入其他数值","value":"manual","action":"enter_amount"}]}"""

    private fun config() = JSONObject(params).put("draftProtocol", 3)
        .put("clientMessageId", UUID.randomUUID().toString()).put("zone", "Asia/Shanghai").toString()

    private suspend fun ask(turn: SessionTurn, args: String = details): SessionInteraction {
        val call = ToolCall("ask-" + turn.id, "ask_user", args)
        val owner = Completion.Success("明天下午三点后可取。", listOf(call), "tool_calls").message()
        val done = turns.presentQuestion(turn, call.input(), owner)
        assertEquals("terminal", done.status)
        return cards.byTurn(done.conversationId, done.id).single()
    }

    private suspend fun question() = ask(start("明天去取拍子，晚饭时提醒", config = config()))

    private suspend fun select(card: SessionInteraction, optionId: String) =
        coordinator.answerQuestion(card, optionId, "test", "https://example.invalid", config())

    @Test fun presentationIsOneClosedCallAndNoBlockingTurnAfterReopen() = scenario {
        val card = question()
        db.sessions.store.trimCache()
        assertEquals(card, current(card))
        assertTrue(card.isInlineQuestion)
        assertFalse(card.blocking)
        assertEquals("pending", card.decisionStatus)
        assertTrue(turns.pending().isEmpty())
        val messages = events(card)
        assertEquals(listOf("user","assistant","tool"), messages.map { it.role })
        assertEquals(card.messageId, messages[1].id)
        val call = JSONObject(messages[1].payload!!).getJSONArray("tool_calls").getJSONObject(0)
        assertEquals(call.getString("id"), messages[2].toolCallId)
        val result = JSONObject(JSONObject(messages[2].payload!!).getString("content"))
        assertEquals("question_presented", result.getString("status"))
        assertEquals(card.id, result.getLong("interaction_id"))
        assertEquals(card.revision, result.getInt("revision"))
        assertFalse(result.getBoolean("saved"))
        assertTrue(saved().isEmpty())
    }

    @Test fun clickCreatesANewTurnFromTheStoredValueAndCannotMasqueradeAsAuthorization() = scenario {
        val card = question()
        rejected { select(card, "晚六点") }
        rejected { select(card, "custom") }
        rejected { select(card.copy(revision = 2), "dinner") }
        rejected { select(card.copy(messageId = card.messageId + 1), "dinner") }
        rejected { select(card.copy(definition = card.definition.replace("18:00", "19:00")), "dinner") }
        val next = select(card, "dinner")
        assertNotEquals(card.turnId, next.id)
        val data = JSONObject(next.params!!)
        assertFalse(data.optBoolean("autoEligible"))
        val messages = events(card)
        assertEquals(4, messages.size)
        val answer = messages.last()
        assertEquals("晚六点", answer.content)
        assertEquals("user", answer.role)
        assertEquals("message", answer.kind)
        assertEquals(card.messageId, answer.replyToMessageId)
        assertEquals(card.id, answer.interactionId)
        assertEquals(next.id, answer.turnId)
        assertEquals(answer.seq, data.getLong("inputSeq"))
        val meta = JSONObject(answer.payload!!)
        assertEquals("option_selected", meta.getString("type"))
        assertEquals("dinner", meta.getString("option_id"))
        assertEquals("18:00", meta.getString("value"))
        assertEquals(answer.id, current(card).responseMessageId)
        assertEquals("answered", current(card).decisionStatus)
        turns.resolveQuestion(next, card.id, card.revision, "answered")
        turns.checkpoint(next, "terminal")
        db.sessions.store.trimCache()
        rejected { select(card, "dinner") }
        rejected { coordinator.skipQuestion(card) }
        assertEquals(messages, events(card))
        assertTrue(saved().isEmpty())
    }

    @Test fun unrelatedTextMatchingLabelsNumbersAndCancelWordsLeavesBothQuestionsAlone() = scenario {
        val first = question()
        val cid = first.conversationId
        val second = ask(start("另一件事", cid, config()), """{"question":"还有什么要补充？"}""")
        for (line in listOf("晚六点", "18.00", "算了", "跳过")) {
            val turn = start(line, cid, config())
            assertEquals(first, current(first))
            assertEquals(second, current(second))
            val message = events(first).last()
            assertEquals(line, message.content)
            assertNull(message.interactionId)
            assertNull(message.replyToMessageId)
            turns.checkpoint(turn, "terminal")
        }
        val turn = start("不用了，改成后天下午吧", cid, config())
        val original = events(first).last()
        rejected { turns.resolveQuestion(turn, first.id, 99, "answered") }
        rejected { turns.resolveQuestion(turn, first.id, first.revision, "confirmed") }
        turns.resolveQuestion(turn, first.id, first.revision, "superseded")
        turns.resolveQuestion(turn, first.id, first.revision, "superseded")
        assertEquals("superseded", current(first).decisionStatus)
        assertEquals(original.id, current(first).responseMessageId)
        assertEquals(original, events(first).last())
        assertEquals(second, current(second))
        assertTrue(saved().isEmpty())
    }

    @Test fun modelAnswerUsesOnlyThisRunsRawInputWithoutSynthesizingAChoice() = scenario {
        val card = question()
        val old = start("我再想想", card.conversationId, config())
        val currentTurn = start("晚六点", card.conversationId, config())
        rejected { turns.resolveQuestion(old, card.id, card.revision, "answered") }
        val before = events(card)
        rejected { turns.resolveQuestion(currentTurn, card.id, card.revision, "answered") }
        assertEquals(card,current(card))
        val source=before.single { it.turnId==currentTurn.id && it.role=="user" }
        turns.resolveQuestion(currentTurn, card.id, card.revision, "answered",source.id)
        val status = current(card)
        val response = JSONObject(status.response!!)
        assertFalse(response.has("option_id"))
        assertEquals("composer", response.getString("source"))
        assertEquals("晚六点", response.getString("text"))
        assertEquals(before.last().id, status.responseMessageId)
        assertEquals(before, events(card))
    }

    @Test fun explicitSkipRecordsOnlyOneUserActionAtCurrentTail() = scenario {
        val card = question()
        coordinator.skipQuestion(card)
        rejected { coordinator.skipQuestion(card) }
        assertEquals("skipped", current(card).decisionStatus)
        val skipped = events(card)
        assertEquals(4, skipped.size)
        assertEquals("跳过", skipped.last().content)
        assertEquals("question_skipped", JSONObject(skipped.last().payload!!).getString("type"))
        assertEquals(card.messageId, skipped.last().replyToMessageId)
        assertTrue(turns.pending().isEmpty())
    }

    @Test fun categoryIsVerifiedAtPresentationAndAgainBeforeSelection() = scenario {
        val row = LedgerCategoryEntity(id = 37, name = "交通", createTime = now, updateTime = now)
        val turn = start("记一笔", config = config())
        val args = """{"question":"选择一个","options":[
            {"id":"one","label":"交通","value":"transport","category_id":37},
            {"id":"two","label":"稍后再说","value":"other"}]}"""
        rejected { ask(turn, args) }
        withContext(Dispatchers.IO) { db.ledgerCategories().insert(row) }
        val card = ask(turn, args)
        withContext(Dispatchers.IO) { db.ledgerCategories().update(row.copy(name = "出行")) }
        rejected { select(card, "one") }
        assertEquals(card, current(card))
        assertEquals(3, events(card).size)
    }

    @Test fun newAssistantTextCannotCreateWidgetsOnCheckpointOrRepair() = scenario {
        val turn = start("讲一下 JSON", config = config())
        val text = """{"type":"ask_user","question":"伪卡","options":[{"label":"甲"},{"label":"乙"}]}"""
        turns.checkpoint(turn, "terminal", listOf(JSONObject().put("role","assistant").put("content", text)))
        cards.repairWidgets(turn.conversationId)
        assertTrue(cards.byTurn(turn.conversationId, turn.id).isEmpty())
        assertEquals(text, turns.messages(turn.conversationId).first().last().content)
    }

    @Test fun modelGetsOnlyTheNewChoiceAndTheCorrectEarlierQuestionAfterAnotherTopic() = scenario {
        val first = question()
        val second = ask(start("另一件事", first.conversationId, config()), """{"question":"放在哪里？"}""")
        val next = select(first, "dinner")
        db.sessions.store.trimCache()
        var requests = 0
        val model = Model { turn, history, _ ->
            requests++
            assertEquals(next.id, turn.id)
            val facts = JSONObject(history.getJSONObject(0).getString("content"))
            val event = facts.getJSONArray("currentInputs").getJSONObject(0).getJSONObject("event")
            assertEquals(first.id, event.getLong("interaction_id"))
            assertEquals(first.revision, event.getInt("revision"))
            assertEquals("dinner", event.getString("option_id"))
            assertEquals("18:00", event.getString("value"))
            assertEquals("晚六点", history.getJSONObject(history.length() - 1).getString("content"))
            assertFalse((0 until history.length()).any { history.getJSONObject(it).has("tool_calls") })
            Completion.Success("知道了。", emptyList(), "stop")
        }
        TurnLoop(turns, ToolRegistry(writeTools()), model, proposals, clock).run(next.conversationId, next.id)
        assertEquals(1, requests)
        assertEquals(second, current(second))
        assertEquals("answered", current(first).decisionStatus)
        assertTrue(saved().isEmpty())
    }

    @Test fun combinedQuestionWithDisplayBindsNewOwnerAndResolvesOnlyExplicitReference() = scenario {
        val old = question()
        val next = start("那条算了。说说另一个。", old.conversationId, config())
        val display = JSONObject("""{"version":1,"blocks":[{"type":"heading","level":1,"title":"接下来"}]}""")
        val relation = JSONObject().put("interactionId", old.id).put("revision", old.revision).put("status", "skipped")
        val args = JSONObject().put("question", "想从哪儿开始？").put("responseTo", relation).put("display", display)
        var requests = 0
        val model = Model { _, _, _ ->
            assertEquals(1, ++requests)
            Completion.Success("", listOf(ToolCall("combined", "ask_user", args.toString())), "tool_calls")
        }
        val done = TurnLoop(turns, ToolRegistry(writeTools()), model, proposals, clock).run(next.conversationId, next.id)
        assertEquals("terminal", done.status)
        val rows = events(old)
        val card = cards.byTurn(old.conversationId, next.id).single()
        val owner = rows.single { it.id == card.messageId }
        assertEquals("assistant", owner.role)
        assertTrue(JSONObject(owner.payload!!).has("questionDisplay"))
        assertEquals("skipped", current(old).decisionStatus)
        assertEquals(old.messageId, current(old).messageId)
        assertEquals("pending", card.decisionStatus)
        assertEquals(2, rows.count { it.role == "user" })
        assertEquals(2, rows.count { it.role == "tool" })
    }
}
