package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.QuestionDefinition
import cn.jkp.qingji.data.conversation.QuestionTarget
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 用实际请求投影和会话仓库核实选项身份，模型替身只指定原卡，不生成任何项目编号或标签。 */
class TargetOptionsTest : ConversationLoopFixture() {
    private val question = "你想把哪件事改到后天？"
    private val originalDate = "2026-12-27"
    private val moved = "2026-12-28"
    private fun item(name: String) = task(name, "dueDate" to originalDate)
    private suspend fun pair() = posted(input("明天去拿拍子，再买一筒球。"), item("拿拍子"), item("买球"))
    private suspend fun next(p: SessionTurn) = input("那个改到后天。", p.conversationId)
    private fun select(id: Any, vararg extra: Pair<String, Any>) =
        calls(call("ask_user", "question" to question, "chooseFromInteractionId" to id, *extra))
    private suspend fun click(q: SessionInteraction, id: String) =
        interactions.questions.answer(q, id, "fixture", "https://example.invalid", config())
    private fun options(q: SessionInteraction) = QuestionDefinition.read(q.definition).options

    @Test fun reviewSeesExactOptionsAndSelectingBothUpdatesOnceWithoutSaving() = scenario {
        val p = pair()
        val original = card(p)
        val rowsBefore = rows(p)
        val t = next(p)
        val raw = select(original.id).copy(text = "这两件事原定明天。")
        val refs = rowsBefore.map { QuestionTarget(original.id, original.revision, it.id) }
        var reviewed: QuestionDefinition? = null
        val model = Model { _, _, tools ->
            val ask = List(tools.length()) { tools.getJSONObject(it).getJSONObject("function") }
                .single { it.getString("name") == "ask_user" }
            val props = ask.getJSONObject("parameters").getJSONObject("properties")
            assertEquals("integer", props.getJSONObject("chooseFromInteractionId").getString("type"))
            assertTrue(props.has("options"))
            raw
        }
        val review = Model { _, history, tools ->
            assertEquals(0, tools.length())
            val packet = JSONObject(history.getJSONObject(1).getString("content"))
            val answer = JSONObject(packet.getString("answer"))
            assertEquals(raw.text, answer.getString("text"))
            val args = answer.getJSONArray("items").getJSONObject(0).getJSONObject("args")
            assertFalse(args.has("chooseFromInteractionId"))
            reviewed = QuestionDefinition.read(args.toString())
            say("""{"result":"supported"}""")
        }
        val asked = TurnLoop(turns, tools, model, writes, clock, answerReview = review).run(t.conversationId, t.id)
        assertEquals("terminal", asked.status)
        db.sessions.store.trimCache()
        val q = card(asked)
        val choices = options(q)
        assertEquals(question, reviewed?.question)
        assertEquals(reviewed?.options, choices)
        assertEquals(listOf("拿拍子", "买球", "两件都改"), choices.map { it.label })
        assertEquals(listOf(refs.take(1), refs.drop(1), refs), choices.map { it.targets })
        assertEquals(q.messageId, messages(t).single { it.role == "assistant" }.id)
        assertEquals(original, card(p))
        val reply = click(q, choices.last().id)
        val event = messages(reply).single()
        assertEquals(q.messageId, event.replyToMessageId)
        assertEquals(refs, QuestionTarget.read(JSONObject(requireNotNull(event.payload))))
        assertEquals(rowsBefore, rows(p))
        val changes = JSONArray(rowsBefore.map {
            JSONObject().put("proposalId", it.id).put("set", JSONObject().put("dueDate", moved))
                .put("fieldOrigins", origins(event.id, "dueDate"))
        })
        respond(reply, calls(call("update_proposal", "interactionId" to original.id,
            "revision" to original.revision, "changes" to changes)))
        assertEquals(original.revision + 1, card(p).revision)
        assertEquals(original.messageId, card(p).messageId)
        assertEquals(listOf(moved, moved), List(2) { fields(p, it).getString("dueDate") })
        assertTrue(rows(p).all { it.status == "placed" })
        assertTrue(taskList().isEmpty())
    }

    @Test fun threeItemsOnOlderCardIgnoreOtherCardsAndAllowTypedResponse() = scenario {
        val p = posted(input("明天取书、还伞、拿包"), item("取书"), item("还伞"), item("拿包"))
        val another = posted(input("明天再取快递，寄信", p.conversationId), item("取快递"), item("寄信"))
        val other = card(another)
        val owner = card(p)
        val q = card(respond(next(p), select(owner.id)))
        val choices = options(q)
        val refs = rows(p).map { QuestionTarget(owner.id, owner.revision, it.id) }
        assertEquals(listOf("取书", "还伞", "拿包", "三件都改"), choices.map { it.label })
        assertEquals(refs.map { listOf(it) } + listOf(refs), choices.map { it.targets })
        val typed = input("只改第二件", p.conversationId)
        assertNull(messages(typed).single().actionKey)
        respond(typed, calls(patch(p, JSONObject().put("dueDate", moved), 1, "responseTo" to link(q))))
        assertEquals("answered", interactions.byTurn(q.conversationId, requireNotNull(q.turnId)).single().decisionStatus)
        assertEquals(listOf(originalDate, moved, originalDate), List(3) { fields(p, it).getString("dueDate") })
        assertEquals(other, card(another))
        assertTrue(taskList().isEmpty())
    }

    @Test fun partialWindowDuplicateIdStaleOrAlteredFactsCannotSupplyTargets() = scenario {
        val p = posted(input("取书还伞拿包"), item("取书"), item("还伞"), item("拿包"))
        val owner = card(p)
        val t = next(p)
        val request = requireNotNull(TurnContext(turns, t).request(JSONArray()))
        val call = select(owner.id)
        val original = request.toString()
        val expanded = call.bindTargetOptions(turns, t, request)
        assertTrue(expanded.calls.single().objectArgs().has("options"))
        assertEquals(original, request.toString())
        suspend fun reject(change: (JSONArray) -> Unit) {
            val copy = JSONArray(original)
            val raw = metadata(copy)
            change(raw.getJSONArray("recentSubjects"))
            copy.getJSONObject(0).put("content", raw.toString())
            assertEquals(call, call.bindTargetOptions(turns, t, copy))
        }
        reject { it.remove(2) }
        reject { it.put(0, it.getJSONObject(1)) }
        reject { it.getJSONObject(0).put("revision", owner.revision + 1) }
        reject { it.getJSONObject(0).put("decision", "confirmed") }
        reject { it.getJSONObject(0).put("interactionId", owner.id + 1) }
        reject { it.getJSONObject(0).getJSONObject("fields").put("title", "伪造") }
        reject { it.getJSONObject(0).remove("proposalId") }
        for (invalid in listOf(select(owner.id + 1), select(owner.id.toString()), select(0),
            select(owner.id, "options" to JSONArray()), select(owner.id, "targets" to JSONArray()))) {
            assertEquals(invalid, invalid.bindTargetOptions(turns, t, request))
        }
        assertEquals(owner, card(p))
        assertTrue(interactions.byTurn(t.conversationId, t.id).isEmpty())
    }

    @Test fun invalidSelectorIsRejectedAndCannotFallThroughToOrdinaryQuestion() = scenario {
        val p = pair()
        val owner = card(p)
        val mixed = select(owner.id, "options" to JSONArray(listOf("第二项", "第一项")))
        val ordinary = calls(call("ask_user", "question" to "请再描述一下要修改的项目。"))
        val t = respond(next(p), mixed, ordinary) { n, history, _ ->
            if (n == 1) {
                assertEquals("rejected", lastResult(history).getString("status"))
                assertFalse(lastResult(history).getBoolean("saved"))
            }
        }
        assertTrue(options(card(t)).isEmpty())
        assertEquals(owner, card(p))
        val manual = calls(call("ask_user", "question" to question, "options" to JSONArray(listOf("拿拍子", "买球"))))
        val q = card(respond(next(p), manual))
        assertEquals(listOf("拿拍子", "买球"), options(q).map { it.label })
        assertTrue(options(q).all { it.targets.isEmpty() })
        assertTrue(taskList().isEmpty())
    }

    @Test fun ambiguousLabelsIncompatibleItemsAndUnsupportedSizesNeedExplicitQuestion() = scenario {
        suspend fun reject(p: SessionTurn) {
            val t = next(p)
            val call = select(card(p).id)
            val history = requireNotNull(TurnContext(turns, t).request(JSONArray()))
            assertEquals(call, call.bindTargetOptions(turns, t, history))
            respond(t, say("先核对一下要改的内容。"))
            assertTrue(interactions.byTurn(t.conversationId, t.id).isEmpty())
        }
        reject(posted(input("同名两件事"), item("取书"), task("取书", "dueDate" to moved)))
        reject(posted(input("两个标题"), item("两件都改"), item("还伞")))
        reject(posted(input("取书，记下一个想法"), item("取书"), idea("试试登山")))
        reject(posted(input("拿包"), item("拿包")))
        reject(posted(input("四件事"), item("甲"), item("乙"), item("丙"), item("丁")))
        assertTrue(taskList().isEmpty())
        assertTrue(ideaList().isEmpty())
    }

    @Test fun manualEditDuringRequestInvalidatesOriginalAndReprojectedFacts() = scenario {
        val p = pair()
        val owner = card(p)
        val t = next(p)
        val memory = TurnContext(turns, t)
        val before = requireNotNull(memory.request(JSONArray()))
        val ask = select(owner.id)
        writes.revise(owner, rows(p).first(), mapOf("title" to "到店取拍子"))
        val after = requireNotNull(memory.request(JSONArray()))
        assertEquals(owner.revision + 1, metadata(after).getJSONArray("recentSubjects").getJSONObject(0).getInt("revision"))
        assertEquals(ask, ask.bindTargetOptions(turns, t, before))
        assertEquals(ask, ask.bindTargetOptions(turns, t, after))
        assertTrue(interactions.byTurn(t.conversationId, t.id).isEmpty())
    }

    @Test fun manualRevisionAfterQuestionInvalidatesEvenUnchangedOption() = scenario {
        val p = pair()
        val owner = card(p)
        val q = card(respond(next(p), select(owner.id)))
        val selected = options(q)[1].id
        writes.revise(owner, rows(p).first(), mapOf("title" to "到店取拍子"))
        db.sessions.store.trimCache()
        assertTrue(runCatching { click(q, selected) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(owner.revision + 1, card(p).revision)
        assertEquals("到店取拍子", fields(p).getString("title"))
        assertEquals("pending", interactions.byTurn(q.conversationId, requireNotNull(q.turnId)).single().decisionStatus)
        assertTrue(taskList().isEmpty())
    }
}
