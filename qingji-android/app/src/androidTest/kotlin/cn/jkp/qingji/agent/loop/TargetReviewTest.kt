package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 两个待确认对象属于同一张卡。目标是否明确只由独立核对端根据原话和既有上下文判断。 */
class TargetReviewTest : ConversationLoopFixture() {
    private val suggestion = "我猜想你指的是第二件事"
    private val question = "你说的是取书还是还伞？"
    private val supported = say("""{"result":"supported"}""")
    private val clarify = say("""{"result":"clarify"}""")

    private fun selected(vararg ids: Long) =
        say(JSONObject().put("result","supported").put("proposalIds",JSONArray(ids.toList())).toString())

    private suspend fun pair() = posted(input("明天取书，顺便还伞"),
        task("取书", "dueDate" to "2026-12-27"), task("还伞", "dueDate" to "2026-12-27"))

    private suspend fun moveSecond(original: SessionTurn) =
        patch(original, JSONObject().put("dueDate", "2026-12-28"), 1)

    private suspend fun checkTarget(
        original: SessionTurn, raw: String, action: ToolCall, verdict: Completion,
        askAgain: Boolean = false,
    ): SessionTurn {
        val originalCard = card(original)
        val before = rows(original)
        val t = input(raw, original.conversationId)
        var attempts = 0
        var checks = 0
        val model = Model { _, history, available ->
            when (++attempts) {
                1 -> calls(action)
                2 -> {
                    assertTrue(askAgain)
                    assertEquals(1, checks)
                    assertEquals(setOf("ask_user"), available.functionNames())
                    assertFalse(suggestion in history.toString())
                    assertEquals(originalCard, card(original))
                    assertEquals(before, rows(original))
                    calls(call("ask_user", "question" to question,
                        "options" to JSONArray(listOf("取书", "还伞", "两件事"))))
                }
                else -> error("不能再次重选目标")
            }
        }
        val reviewer = Model { _, history, available ->
            assertEquals(0, available.length())
            val packet = JSONObject(history.getJSONObject(1).getString("content"))
            val answer = packet.getString("answer")
            when (++checks) {
                1 -> {
                    assertTrue(packet.getBoolean("targetCheck"))
                    val conversation = packet.getJSONArray("conversation")
                    val subjects = metadata(conversation).getJSONArray("recentSubjects")
                    assertEquals(2, subjects.length())
                    val candidates = List(2) { subjects.getJSONObject(it) }
                    assertEquals(before.map { it.id }.toSet(), candidates.map { it.getLong("proposalId") }.toSet())
                    assertTrue(candidates.all { it.getLong("interactionId") == originalCard.id &&
                        it.getString("decision") == "pending" })
                    assertTrue(raw in conversation.toString())
                    assertFalse(suggestion in history.toString())
                    assertFalse("不能将主模型选中的项目交给核对端", "proposalId" in answer)
                    assertFalse(action.arguments in answer)
                    if (verdict==supported) selected(before[1].id) else verdict
                }
                2 -> {
                    assertFalse(packet.optBoolean("targetCheck"))
                    if (askAgain) {
                        assertEquals(2, attempts)
                        assertTrue(question in answer)
                    } else {
                        assertEquals(1,attempts)
                        assertEquals(supported,verdict)
                        val projection=packet.getJSONArray("taskProjection").getJSONObject(0)
                        assertEquals(before[1].id,projection.getLong("proposalId"))
                    }
                    supported
                }
                else -> error("目标核对不得反复请求")
            }
        }
        val end = TurnLoop(turns, tools, model, writes, clock, answerReview = reviewer)
            .run(t.conversationId, t.id)
        assertEquals(if (askAgain) 2 else 1, attempts)
        assertEquals(if (verdict==supported) 2 else attempts, checks)
        db.sessions.store.trimCache()
        assertTrue(taskList().isEmpty())
        assertTrue(rows(t).isEmpty())
        if (verdict != supported) {
            assertEquals(originalCard, card(original))
            assertEquals(before, rows(original))
            assertFalse(messages(t).any { suggestion in it.content.orEmpty() })
        }
        if (askAgain) {
            val q = card(t)
            assertEquals("terminal", end.status)
            assertNull(q.batchId)
            assertEquals("pending", q.decisionStatus)
            assertEquals(question, JSONObject(q.definition).getString("question"))
            assertEquals(q.messageId, messages(t).single { it.role == "assistant" }.id)
            assertNotEquals(originalCard.messageId, q.messageId)
        } else {
            assertTrue(interactions.byTurn(t.conversationId, t.id).isEmpty())
        }
        return end
    }

    @Test fun reviewerIdentifiesADifferentItemEvenThoughBothModelsConsiderItUnambiguous() = scenario {
        val original = pair()
        checkTarget(original,"只把取书挪到后天",moveSecond(original),selected(rows(original)[0].id),askAgain=true)
    }

    @Test fun cancellingABatchNeedsAgreementOnEveryItem() = scenario {
        val original = pair()
        val p = card(original)
        val cancel=call("cancel_proposal","interactionId" to p.id,"revision" to p.revision)
        checkTarget(original,"不需要买伞了",cancel,selected(rows(original)[1].id),askAgain=true)
    }

    @Test fun incompleteOrInvalidIdsCannotAuthorizeMutation() = scenario {
        for (invalid in listOf(selected(),selected(1,1),selected(-1),say("""{"result":"supported","proposalIds":["2"]}"""))) {
            val original=pair()
            checkTarget(original,"改到后天",moveSecond(original),invalid)
        }
    }

    @Test fun ambiguousUpdateWithoutFeedbackRequiresOneReviewedQuestion() = scenario {
        val original = pair()
        checkTarget(original, "那个改到后天", moveSecond(original), clarify, askAgain = true)
    }

    @Test fun guessedCancellationFeedbackCannotBiasTheIndependentCheck() = scenario {
        val original = pair()
        val p = card(original)
        val cancel = call("cancel_proposal", "interactionId" to p.id, "revision" to p.revision,
            "feedback" to suggestion)
        checkTarget(original, "那个不要了", cancel, clarify, askAgain = true)
    }

    @Test fun unavailableMalformedAndNegativeReviewsCannotChangeTheBatch() = scenario {
        for (verdict in listOf(Completion.Failure("timeout", "模拟核对超时"), say("无结论"),
            say("""{"result":"unsupported"}"""), say("""{"result":"supported","extra":true}"""))) {
            val original = pair()
            checkTarget(original, "那个挪到后天", moveSecond(original), verdict)
        }
    }

    @Test fun unambiguousUpdateKeepsTheOtherItemAndTheOriginalMessage() = scenario {
        val original = pair()
        val p = card(original)
        val ids = rows(original).map { it.id }
        val end = checkTarget(original, "只把还伞改到后天", moveSecond(original), supported)
        assertEquals("terminal", end.status)
        val revised = card(original)
        assertEquals(p.id, revised.id)
        assertEquals(p.messageId, revised.messageId)
        assertEquals(p.revision + 1, revised.revision)
        assertEquals(ids, rows(original).map { it.id })
        assertEquals("2026-12-27", fields(original, 0).getString("dueDate"))
        assertEquals("2026-12-28", fields(original, 1).getString("dueDate"))
        assertTrue(rows(original).all { it.status == "placed" })
    }

    @Test fun reconsideringAQuestionMaySuggestOneAdditionButNeverAutoSave() = scenario {
        strict = false
        val t = input("添加待办，取书")
        val rejected = "你要借哪本书？"
        val bad = call("ask_user", "question" to rejected)
        val replacement = task("取书", "explicit" to true, "fieldOrigins" to origins(source(t), "title"))
        var checks = 0
        var attempts = 0
        val reviewer = Model { _, history, available ->
            assertEquals(0, available.length())
            val data = JSONObject(history.getJSONObject(1).getString("content"))
            assertFalse(data.optBoolean("targetCheck"))
            if (++checks == 1) {
                assertTrue(rejected in data.getString("answer"))
                say("""{"result":"reconsider"}""")
            } else {
                assertEquals(2, checks)
                assertTrue("propose_task" in data.getString("answer"))
                assertFalse(rejected in data.getString("answer"))
                say("""{"result":"supported"}""")
            }
        }
        val model = Model { _, _, available ->
            when (++attempts) {
                1 -> calls(bad)
                2 -> {
                    assertEquals(1, checks)
                    assertTrue("propose_task" in available.functionNames())
                    assertTrue(interactions.byTurn(t.conversationId, t.id).isEmpty())
                    calls(replacement)
                }
                else -> error("不能重复调用或转入自动授权")
            }
        }
        val end = TurnLoop(turns, tools, model, writes, clock, answerReview = reviewer)
            .run(t.conversationId, t.id)
        assertTrue(end.detachedDraft)
        assertEquals(2, attempts)
        assertEquals(2, checks)
        db.sessions.store.trimCache()
        val p = card(t)
        assertNotNull(p.batchId)
        assertEquals("pending", p.decisionStatus)
        assertEquals("placed", rows(t).single().status)
        assertEquals("取书", fields(t).getString("title"))
        assertTrue(taskList().isEmpty())
        val events = messages(t)
        assertFalse(events.any { rejected in it.content.orEmpty() || rejected in it.payload.orEmpty() })
        assertEquals(p.messageId, events.single { it.role == "assistant" }.id)
        assertEquals(replacement.id, events.single { it.role == "tool" }.toolCallId)
    }
}
