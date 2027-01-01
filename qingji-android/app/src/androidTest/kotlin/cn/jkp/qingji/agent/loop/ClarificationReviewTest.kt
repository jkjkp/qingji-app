package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 真实运行循环和会话文件，只把主模型与只读复核替换成可计数的固定响应。 */
class ClarificationReviewTest : ConversationLoopFixture() {
    private val rejectedCopy = "晚七点前办完就行"
    private val prompt = "你希望几点开始？"

    private fun question() = call("ask_user", "question" to prompt,
        "options" to JSONArray(listOf("上午九点", "下午三点")))

    private suspend fun exercise(
        turn: SessionTurn, first: Completion.Success, retry: Completion.Success,
        secondVerdict: String? = """{"result":"supported"}""",
    ): SessionTurn {
        val original = source(turn)
        var attempts = 0
        var checks = 0
        val model = Model { _, history, available ->
            when (++attempts) {
                1 -> {
                    assertTrue("propose_task" in available.functionNames())
                    first
                }
                2 -> {
                    assertEquals(1, checks)
                    assertEquals(setOf("ask_user"), available.functionNames())
                    assertEquals(1, available.length())
                    assertFalse("被拒文案不能作为既有回答回传", rejectedCopy in history.toString())
                    assertTrue(interactions.byTurn(turn.conversationId, turn.id).isEmpty())
                    assertTrue(rows(turn).isEmpty())
                    assertTrue(taskList().isEmpty())
                    retry
                }
                else -> error("澄清不得再次补调或调用自动提交复核")
            }
        }
        val verifier = Model { _, history, tools ->
            assertEquals(0, tools.length())
            val packet = JSONObject(history.getJSONObject(1).getString("content"))
            val answer = packet.getString("answer")
            when (++checks) {
                1 -> {
                    assertTrue(rejectedCopy in answer)
                    say("""{"result":"clarify"}""")
                }
                2 -> {
                    assertEquals(2, attempts)
                    assertTrue(prompt in answer)
                    assertFalse(rejectedCopy in answer)
                    say(requireNotNull(secondVerdict))
                }
                else -> error("澄清复核不能开启下一轮复核")
            }
        }
        val end = TurnLoop(turns, tools, model, writes, clock, answerReview = verifier)
            .run(turn.conversationId, turn.id)
        assertEquals(2, attempts)
        assertEquals(if (secondVerdict == null) 1 else 2, checks)
        db.sessions.store.trimCache()
        assertEquals(original, source(turn))
        assertFalse(messages(turn).any { rejectedCopy in it.content.orEmpty() || rejectedCopy in it.payload.orEmpty() })
        assertTrue(rows(turn).isEmpty())
        assertTrue(taskList().isEmpty())
        assertTrue(entries().isEmpty())
        return end
    }

    private suspend fun assertPublished(end: SessionTurn, ask: ToolCall) {
        assertEquals("terminal", end.status)
        val q = card(end)
        assertNull(q.batchId)
        assertFalse(q.blocking)
        assertEquals("pending", q.decisionStatus)
        assertEquals(prompt, JSONObject(q.definition).getString("question"))
        val events = messages(end)
        val owner = events.single { it.role == "assistant" }
        assertEquals(owner.id, q.messageId)
        val published = JSONObject(owner.payload!!).getJSONArray("tool_calls")
        assertEquals(1, published.length())
        assertEquals(ask.id, published.getJSONObject(0).getString("id"))
        val result = events.single { it.role == "tool" }
        assertEquals(ask.id, result.toolCallId)
        val receipt = JSONObject(JSONObject(result.payload!!).getString("content"))
        assertEquals("question_presented", receipt.getString("status"))
        assertEquals(q.id, receipt.getLong("interaction_id"))
        assertEquals(q.revision, receipt.getInt("revision"))
        assertFalse(receipt.getBoolean("saved"))
    }

    private suspend fun assertUnpublished(end: SessionTurn) {
        assertFalse(end.status == "running")
        assertTrue(interactions.byTurn(end.conversationId, end.id).isEmpty())
        assertFalse(messages(end).any {
            it.role == "assistant" && prompt in it.content.orEmpty() || "question_presented" in it.payload.orEmpty()
        })
    }

    @Test fun proseIsReplacedByOneReviewedQuestionOnItsOwnMessage() = scenario {
        val t = input("明天办证，帮我安排个时间")
        val ask = question()
        assertPublished(exercise(t, say(rejectedCopy), calls(ask)), ask)
    }

    @Test fun proposalWithQuestionCannotFallThroughToAutomaticAddition() = scenario {
        strict = false
        val t = input("加个待办，明天办证，开始时间我再说")
        val guess = task("办证", "explicit" to true, "question" to "$rejectedCopy，确认吗？",
            "fieldOrigins" to origins(source(t), "title"))
        val ask = question()
        val end = exercise(t, calls(guess), calls(ask))
        assertPublished(end, ask)
        assertFalse(messages(t).any { it.toolCallId == guess.id })
    }

    @Test fun omittingOptionalQuestionCannotBypassClarification() = scenario {
        strict = false
        val t = input("买份文件夹，十五元")
        val guess = task("买文件夹", "note" to rejectedCopy, "explicit" to true,
            "fieldOrigins" to origins(source(t), "title"))
        val ask = question()
        assertPublished(exercise(t, calls(guess), calls(ask)), ask)
        assertFalse(messages(t).any { it.toolCallId == guess.id })
    }

    @Test fun rejectedProposalDoesNotConsumeOlderQuestionOrItsVersion() = scenario {
        val prior = respond(input("准备办证"), calls(call("ask_user", "question" to "要安排哪天？")))
        val previous = card(prior)
        val t = input("下周哪天有空？", prior.conversationId)
        val guess = task("办证", "question" to "$rejectedCopy，确认吗？", "responseTo" to link(previous))
        val ask = question()
        assertPublished(exercise(t, calls(guess), calls(ask)), ask)
        assertEquals(previous, card(prior))
    }

    @Test fun onlyAnIsolatedQuestionMayBeAcceptedOnRetry() = scenario {
        strict = false
        repeat(4) { variant ->
            val t = input("新建待办，办证时间待定")
            val order = task("办证", "explicit" to true, "fieldOrigins" to origins(source(t), "title"))
            val invalid = when (variant) {
                0 -> calls(order)
                1 -> calls(question(), order)
                2 -> say(prompt)
                else -> calls(call("render_message", "version" to 1, "blocks" to JSONArray(),
                    "unfulfilledAdd" to "propose_task"))
            }
            assertUnpublished(exercise(t, say(rejectedCopy), invalid, null))
        }
    }

    @Test fun deniedOrRepeatedClarificationCannotTriggerAnotherRepair() = scenario {
        for (verdict in listOf("""{"result":"unsupported"}""", """{"result":"clarify"}""",
            """{"result":"missing","tool":"propose_task"}""")) {
            val t = input("明天办证")
            assertUnpublished(exercise(t, say(rejectedCopy), calls(question()), verdict))
        }
    }

    @Test fun invalidQuestionArgumentsDoNotBuyAnAdditionalModelCall() = scenario {
        val t = input("明天办证")
        val invalid = call("ask_user", "question" to prompt, "options" to JSONArray(listOf("只有一个选项")))
        assertUnpublished(exercise(t, say(rejectedCopy), calls(invalid)))
    }
}
