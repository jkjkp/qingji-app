package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.ui.chat.ChatBlock
import cn.jkp.qingji.ui.chat.MappedChat
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 只替代主模型和只读复核端。消息、问卡、修订、取消和历史重读都走实际派发路径。 */
class CardFactReviewTest : ConversationLoopFixture() {
    private val incorrect = "已经保存并开启了提醒"
    private val prefix = "需要先确认取件时间。"
    private val heading = "取件安排"
    private val question = "准备几点去？"

    private suspend fun reviewed(
        turn: SessionTurn, vararg replies: Completion, verdicts: List<Boolean>,
    ): List<String> {
        var next = 0
        val model = Model { _, _, _ -> replies[next++] }
        val assessed = mutableListOf<String>()
        val verifier = Model { _, history, capabilities ->
            assertEquals(0, capabilities.length())
            assertEquals("system", history.getJSONObject(0).getString("role"))
            val packet = JSONObject(history.getJSONObject(1).getString("content"))
            assessed.add(packet.getString("answer"))
            val ok = verdicts[assessed.lastIndex]
            say(if (ok) """{"result":"supported"}""" else """{"result":"unsupported"}""")
        }
        TurnLoop(turns, tools, model, writes, clock, answerReview = verifier).run(turn.conversationId, turn.id)
        assertEquals("主模型调用次数", replies.size, next)
        assertEquals("只读复核调用次数", verdicts.size, assessed.size)
        return assessed
    }

    private fun ask(lead: String, title: String, prompt: String): Completion.Success {
        val display = JSONObject().put("version", 1).put("blocks", JSONArray().put(
            JSONObject().put("type", "heading").put("level", 2).put("title", title)
        ))
        fun option(id: String, label: String) = JSONObject().put("id", id).put("label", label).put("value", id)
        val choices = JSONArray().put(option("early", "午后两点")).put(option("late", "晚六点"))
        val tool = call("ask_user", "question" to prompt, "options" to choices, "display" to display)
        return Completion.Success(lead, listOf(tool), "tool_calls")
    }

    private suspend fun noFalseSuccess(turn: SessionTurn) {
        val visible = messages(turn).filter { it.role == "assistant" }.mapNotNull { it.content }
        assertFalse(visible.any { incorrect in it })
        assertTrue(taskList().isEmpty())
    }

    @Test fun rejectedQuestionCannotPublishAnyBlockAndCanBeReaskedOnce() = scenario {
        val t = input("去取拍子，先确认时间")
        val replacement = "哪一天去取？"
        val checks = reviewed(t, ask("$incorrect。", "被拒的标题", question),
            calls(call("ask_user", "question" to replacement)), verdicts = listOf(false, true))
        for (part in listOf(incorrect, "被拒的标题", question, "午后两点", "晚六点"))
            assertTrue("复核遗漏可见内容 $part", part in checks.first())
        assertTrue(replacement in checks.last())
        db.sessions.store.trimCache()
        val q = card(t)
        assertEquals(replacement, JSONObject(q.definition).getString("question"))
        val owner = messages(t).single { it.role == "assistant" }
        assertEquals(q.messageId, owner.id)
        assertFalse(JSONObject(owner.payload!!).has("questionDisplay"))
        assertEquals(1, messages(t).count { it.role == "tool" })
        assertTrue(rows(t).isEmpty())
        noFalseSuccess(t)
    }

    @Test fun acceptedTextSnapshotAndQuestionSurviveDispatchAndReloadAsOneMessage() = scenario {
        val t = input("先说安排，再问我取件时间")
        val checked = reviewed(t, ask(prefix, heading, question), verdicts = listOf(true)).single()
        for (part in listOf(prefix, heading, question, "午后两点", "晚六点"))
            assertTrue("复核遗漏可见内容 $part", part in checked)
        db.sessions.store.trimCache()
        val q = card(t)
        val events = messages(t)
        val owner = events.single { it.role == "assistant" }
        assertEquals(q.messageId, owner.id)
        assertEquals(prefix, owner.content)
        val display = JSONObject(owner.payload!!).getJSONObject("questionDisplay")
        assertEquals(heading, StructuredSnapshots.plainText(display.toString()))
        val result = events.single { it.role == "tool" }
        val receipt = JSONObject(JSONObject(result.payload!!).getString("content"))
        assertEquals("question_presented", receipt.getString("status"))
        assertEquals(q.id, receipt.getLong("interaction_id"))
        assertFalse(receipt.getBoolean("saved"))
        val chat = MappedChat(t.conversationId, emptyList()).update(events, listOf(q), emptyMap())
        val entry = chat.entries.single { it.role == "assistant" }
        assertEquals(owner.id, entry.id)
        assertEquals(listOf(ChatBlock.Text::class, ChatBlock.Structured::class, ChatBlock.Choice::class),
            entry.blocks.map { it::class })
        assertEquals(prefix, (entry.blocks.first() as ChatBlock.Text).text)
        val choice = entry.blocks.last() as ChatBlock.Choice
        assertEquals(question, choice.widget.question)
        assertEquals(listOf("early", "late"), choice.options!!.map { it.id })
        assertEquals("terminal", turns.turn(t.conversationId, t.id).status)
        assertTrue(taskList().isEmpty())
    }

    @Test fun rejectedProposalQuestionLeavesTheReviewableOperationIntact() = scenario {
        val t = input("新建待办，取拍子")
        val check = reviewed(t, calls(task("取拍子", "question" to "$incorrect。还需要别的吗？")),
            verdicts = listOf(false)).single()
        assertTrue(incorrect in check)
        db.sessions.store.trimCache()
        val p = card(t)
        assertEquals("pending", p.decisionStatus)
        assertEquals("placed", rows(t).single().status)
        assertEquals("取拍子", fields(t).getString("title"))
        val entry = MappedChat(t.conversationId, emptyList()).update(
            messages(t), listOf(p), mapOf(requireNotNull(p.batchId) to rows(t))
        ).entries.single { it.id == p.messageId }
        assertEquals(p, entry.blocks.filterIsInstance<ChatBlock.Proposal>().single().interaction)
        assertFalse(entry.blocks.filterIsInstance<ChatBlock.Text>().any { incorrect in it.text })
        noFalseSuccess(t)
    }

    @Test fun feedbackReviewerCannotTurnAnEditIntoAnotherQuestion() = scenario {
        val original=posted(input("明天取书"),task("取书","startDate" to "2026-12-27"))
        for ((i,verdict) in listOf("clarify","reconsider","missing").withIndex()) {
            val edit=input("改为下午${i+1}点开始",original.conversationId)
            val time="1${i+3}:00"
            val request=patch(original,JSONObject().put("startTime",time),0,"feedback" to incorrect)
            var n=0
            val model=Model { _,_,_-> check(n++==0); calls(request) }
            val verifier=Model { _,_,_-> say(JSONObject().put("result",verdict).toString()) }
            TurnLoop(turns,tools,model,writes,clock,answerReview=verifier).run(edit.conversationId,edit.id)
            assertEquals(1,n)
            assertEquals(time,fields(original).getString("startTime"))
            assertEquals("pending",card(original).decisionStatus)
            assertTrue(interactions.byTurn(edit.conversationId,edit.id).isEmpty())
            noFalseSuccess(edit)
        }
    }

    @Test fun rejectedFeedbackStillPatchesAndCancelsOnlyTheOriginalProposal() = scenario {
        val original = posted(input("新建待办，取拍子"), task("取拍子"))
        val before = card(original)
        val amend = input("加个备注，带凭证", original.conversationId)
        val change = patch(original, JSONObject().put("note", "带凭证"), 0, "feedback" to "$incorrect。")
        assertTrue(incorrect in reviewed(amend, calls(change), verdicts = listOf(false)).single())
        db.sessions.store.trimCache()
        val updated = card(original)
        assertEquals(before.messageId, updated.messageId)
        assertEquals(before.revision + 1, updated.revision)
        assertEquals("带凭证", fields(original).getString("note"))
        assertEquals("placed", rows(original).single().status)
        assertTrue(messages(amend).any { it.role == "assistant" && !it.content.isNullOrBlank() })
        noFalseSuccess(amend)

        val cancel = input("那条不用加了", original.conversationId)
        val stop = call("cancel_proposal", "interactionId" to updated.id,
            "revision" to updated.revision, "feedback" to "$incorrect。")
        assertTrue(incorrect in reviewed(cancel, calls(stop), verdicts = listOf(false)).single())
        db.sessions.store.trimCache()
        assertEquals("cancelled", card(original).decisionStatus)
        assertEquals(before.messageId, card(original).messageId)
        assertEquals("cancelled", rows(original).single().status)
        assertTrue(messages(cancel).any { it.role == "assistant" && !it.content.isNullOrBlank() })
        noFalseSuccess(cancel)
    }
}
