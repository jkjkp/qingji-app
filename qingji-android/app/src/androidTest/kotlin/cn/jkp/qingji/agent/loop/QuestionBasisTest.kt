package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.QuestionDefinition
import cn.jkp.qingji.data.conversation.isQuestionBasis
import cn.jkp.qingji.data.conversation.presentQuestion
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 补问的发起人和该事项更早的条件可以在不同回合。只记录依据，不能恢复旧授权。 */
class QuestionBasisTest : ConversationLoopFixture() {
    private val original = "明天去拿拍子，下午三点后，晚饭时间提醒。"
    private val again = "重新添加一下\n晚饭时间提醒"
    private fun ask(vararg extra: Pair<String,Any>) = calls(call("ask_user","question" to "晚饭几点提醒？",*extra))
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    private fun JSONObject.basis() = getJSONArray("basisMessageIds").let { a -> List(a.length()) { a.getLong(it) } }
    private suspend fun lookup(turn: SessionTurn,key: String,id: Long): List<JSONObject> =
        TurnContext(turns,turn).tools.prepare(call(GET_HISTORY,key to id)).run().getJSONArray("items").objects()

    @Test fun skipAndReopenKeepSeparateQuestionAndOriginalBasisAfterReload() = scenario {
        val first = respond(input(original),ask())
        val cid = first.conversationId
        val sourceId = source(first)
        interactions.questions.skip(card(first))
        val skipped = card(first)
        val second = respond(input(again,cid),ask("basisMessageIds" to JSONArray(listOf(sourceId))))
        val subject = source(second)
        db.sessions.store.trimCache()
        val current = card(second)
        assertEquals(listOf(sourceId),JSONObject(current.definition).basis())
        assertNotEquals(current.messageId,skipped.messageId)
        assertEquals(DecisionStatus.Skipped,skipped.decisionStatus)
        assertEquals(DecisionStatus.Pending,current.decisionStatus)
        val answer = input("六点半",cid)
        val packet = metadata(requireNotNull(TurnContext(turns,answer).request(JSONArray())))
        val fact = packet.getJSONArray("recentQuestions").objects().single { it.getLong("interactionId")==current.id }
        assertEquals(subject,fact.getLong("subject"))
        assertEquals(listOf(sourceId),fact.basis())
        for ((key,id) in listOf("subject" to subject,"messageId" to current.messageId,"messageId" to sourceId)) {
            val history = lookup(answer,key,id)
            assertEquals(original,history.single { it.getLong("messageId")==sourceId }.getString("text"))
            assertEquals(again,history.single { it.getLong("messageId")==subject }.getString("text"))
            val question = history.single { it.getLong("messageId")==current.messageId }
            assertEquals(listOf(sourceId),question.getJSONArray("facts").getJSONObject(0).basis())
        }
        assertEquals(skipped,card(first))
        assertTrue(taskList().isEmpty())
        assertTrue(rows(second).isEmpty())
    }

    @Test fun earlierConditionPrecedesUnrelatedHistoryWhenOriginalQuestionWasEvicted() = scenario {
        val first = respond(input(original),ask())
        val cid = first.conversationId
        val sourceId = source(first)
        interactions.questions.skip(card(first))
        val old = card(first)
        repeat(6) { i ->
            respond(input("另一个事项 $i",cid),calls(call("ask_user","question" to "第 $i 项的时间？")))
        }
        val second = respond(input(again,cid),ask("basisMessageIds" to JSONArray(listOf(sourceId))))
        val more = input("先聊其他事",cid)
        turns.checkpoint(more,"terminal",List(120) { assistant("无关的历史条目 $it") })
        db.sessions.store.trimCache()
        val answer = input("刚才那件，六点半提醒",cid)
        val memory = TurnContext(turns,answer)
        val packet = metadata(requireNotNull(memory.request(JSONArray())))
        val questions = packet.getJSONArray("recentQuestions").objects()
        val current = card(second)
        assertFalse(questions.any { it.getLong("interactionId")==old.id })
        assertTrue(questions.any { it.getLong("interactionId")==current.id })
        assertTrue(packet.getJSONObject("summary").getBoolean("partial"))
        assertTrue(sourceId in memory.visibleUserIds)
        assertEquals(original,packet.getJSONArray("history").objects().single {
            it.getLong("messageId")==sourceId
        }.getString("text"))
        assertTrue(taskList().isEmpty())
    }

    @Test fun assistantMessageCannotSupplyBasisOrCloseAnEarlierQuestion() = scenario {
        val first = respond(input(original),ask())
        val old = card(first)
        val next = input(again,first.conversationId)
        respond(next,ask("basisMessageIds" to JSONArray(listOf(old.messageId)),
            "responseTo" to link(old,"superseded")),say("我还需要核对一下。")) { i,h,_ ->
            if (i==1) assertTrue(lastResult(h).has("error"))
        }
        db.sessions.store.trimCache()
        assertEquals(old,card(first))
        assertTrue(interactions.byTurn(first.conversationId,next.id).isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun rejectsMalformedAndDuplicateReferencesButPreservesLegacyQuestions() {
        val legacy = QuestionDefinition.read("""{"question":"几点？","options":["六点","七点"]}""")
        assertFalse(legacy.json("legacy").has("basisMessageIds"))
        assertEquals(2,legacy.options.size)
        for (bad in listOf(JSONObject.NULL,3,"1",JSONArray(),JSONArray("[1,1]"),JSONArray("[1.5]"),
            JSONArray("[0]"),JSONArray("[-1]"),JSONArray("""["2"]"""),JSONArray((1..9).toList()))) {
            val data = JSONObject().put("question","什么时候？").put("basisMessageIds",bad)
            assertTrue("应拒绝 $bad",runCatching { QuestionDefinition.read(data.toString()) }
                .exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun laterQuestionCanDistinguishRemovedDeadlineFromAnUnspecifiedField() = scenario {
        val first = posted(input("明天下午三点后去拿拍子"),
            task("取拍子","dueDate" to "2026-12-27","dueTime" to "15:30"))
        val correction = input("？",first.conversationId)
        val correctionId = source(correction)
        respond(correction,calls(patch(first,JSONObject().put("startDate","2026-12-27").put("startTime","15:00"),0,
            "clear" to JSONArray(listOf("dueDate","dueTime")),
            "fieldOrigins" to origins(correctionId,"dueDate","dueTime"))))
        db.sessions.store.trimCache()
        val next = input("你看着来",first.conversationId)
        val packet = metadata(requireNotNull(TurnContext(turns,next).request(JSONArray())))
        val item = packet.getJSONArray("recentSubjects").getJSONObject(0)
        val facts = item.getJSONObject("fieldOrigins")
        for (field in listOf("dueDate","dueTime")) {
            assertEquals("clear",facts.getJSONObject(field).getString("operation"))
            assertEquals(correctionId,facts.getJSONObject(field).getLong("messageId"))
        }
        assertEquals("set",facts.getJSONObject("startTime").getString("operation"))
        assertTrue(taskList().isEmpty())
    }

    @Test fun hiddenSourceMustBeReadBeforeItCanBecomeQuestionBasis() = scenario {
        val old = respond(input(original),say("可以稍后再安排。"))
        val id = source(old)
        val cid = old.conversationId
        turns.checkpoint(input("其他事情",cid),"terminal",List(120) { assistant("旧消息 $it") })
        val next = input(again,cid)
        val memory = TurnContext(turns,next)
        assertNotNull(memory.request(JSONArray()))
        assertFalse(id in memory.visibleUserIds)
        val basis = JSONArray(listOf(id))
        respond(next,ask("basisMessageIds" to basis),calls(call(GET_HISTORY,"messageId" to id)),
            calls(call("ask_user","question" to "几点提醒你去取拍子？","basisMessageIds" to basis))) { n,h,_ ->
            if (n==1) assertTrue(lastResult(h).has("error"))
            if (n==2) assertEquals(original,lastResult(h).getJSONArray("items").objects().single {
                it.getLong("messageId")==id
            }.getString("text"))
        }
        db.sessions.store.trimCache()
        assertEquals(listOf(id),JSONObject(card(next).definition).basis())
        assertTrue(taskList().isEmpty())
    }

    @Test fun buttonAnswerCanSupplyEvidenceWithoutBecomingAnAuthorization() = scenario {
        val first = respond(input(original),ask("options" to JSONArray(listOf("18:00","18:30"))))
        val owner = card(first)
        val selected = interactions.questions.answer(owner,"option_2","fixture","https://example.invalid",config())
        val choiceId = source(selected)
        val ids = listOf(source(first),choiceId)
        respond(selected,calls(call("ask_user","question" to "在哪家门店取拍子？","basisMessageIds" to JSONArray(ids))))
        db.sessions.store.trimCache()
        assertEquals(DecisionStatus.Answered,card(first).decisionStatus)
        assertEquals(choiceId,card(first).responseMessageId)
        assertEquals(ids,JSONObject(card(selected).definition).basis())
        val continuation = input("东门店",first.conversationId)
        val history = lookup(continuation,"messageId",card(selected).messageId)
        assertEquals("18:30",history.single { it.getLong("messageId")==choiceId }.getString("text"))
        assertEquals(original,history.single { it.getLong("messageId")==ids.first() }.getString("text"))
        assertTrue(taskList().isEmpty())
        assertTrue(rows(selected).isEmpty())
    }

    @Test fun storageRejectsSkippedActionAndCannotLookBeyondTheInputCutoff() = scenario {
        val first = respond(input(original),ask())
        val from = source(first)
        interactions.questions.skip(card(first))
        val skipped = card(first)
        val action = requireNotNull(skipped.responseMessageId)
        val next = input(again,first.conversationId)
        val newer = source(next)
        val cutoff = JSONObject(requireNotNull(first.params)).getLong("inputSeq")
        turns.inspectSession(first.conversationId) { state ->
            assertTrue(state.isQuestionBasis(from,cutoff))
            assertFalse(state.isQuestionBasis(newer,cutoff))
            assertFalse(state.isQuestionBasis(action,state.lastSeq))
        }
        val reply = ask("basisMessageIds" to JSONArray(listOf(from,action)))
        val invalid = runCatching { turns.presentQuestion(next,reply.calls.single().input(),reply.message()) }
        assertTrue(invalid.exceptionOrNull() is IllegalArgumentException)
        db.sessions.store.trimCache()
        assertEquals(skipped,card(first))
        assertTrue(interactions.byTurn(first.conversationId,next.id).isEmpty())
        assertTrue(taskList().isEmpty())
    }
}
