package cn.jkp.qingji.agent.loop

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConversationFollowUpTest : ConversationLoopFixture() {
    @Test fun protocolCorrectionDoesNotConsumeTheOpportunityToAskAQuestion() = scenario {
        val original = posted(input("明天下午三点后取件"), task("取件","startDate" to "2026-12-27","startTime" to "15:00"))
        val prior = card(original)
        val t = input("你看着来",original.conversationId)
        var n = 0
        val main = Model { _,_,tools ->
            when (++n) {
                1 -> say("""{"fieldOrigins":{}}""")
                2 -> say("想安排在什么时间？")
                3 -> {
                    assertEquals(setOf("ask_user"),tools.functionNames())
                    calls(call("ask_user","question" to "还要安排提醒吗？"))
                }
                else -> error("不能重复重试")
            }
        }
        var checks = 0
        val review = Model { _,_,_ ->
            say(if (++checks==1) """{"result":"clarify"}""" else """{"result":"supported"}""")
        }
        val end = TurnLoop(turns,tools,main,writes,clock,answerReview=review).run(t.conversationId,t.id)
        assertEquals(3,n)
        assertEquals(2,checks)
        assertNull(end.lastError)
        assertEquals(prior,card(original))
        assertEquals("pending",card(t).decisionStatus)
        assertTrue(taskList().isEmpty())
    }

    @Test fun questionsAreReadableInTheOriginalSequenceAndCarryTheirOwnEvidence() = scenario {
        val first = respond(input("明天去拿拍子，下午三点后，晚饭时间提醒。"),
            calls(call("ask_user","question" to "晚餐几点？")))
        val original = source(first)
        interactions.questions.skip(card(first))
        val again = input("重新添加一下，晚饭时间提醒",first.conversationId)
        val refs = JSONArray().put(original).put(source(again))
        val ask = call("ask_user","question" to "拿拍子想在几点提醒？","basisMessageIds" to refs)
        val next = respond(again,calls(ask)) { _,_,definitions ->
            val fn = (0 until definitions.length()).map { definitions.getJSONObject(it).getJSONObject("function") }
                .single { it.getString("name")=="ask_user" }
            val required = fn.getJSONObject("parameters").getJSONArray("required")
            assertTrue((0 until required.length()).any { required.getString(it)=="basisMessageIds" })
        }
        val current = input("六点半",first.conversationId)
        val request = TurnContext(turns,current).request(JSONArray())!!
        val h = metadata(request).getJSONArray("history")
        val dialogue = List(h.length()) { h.getJSONObject(it) }
        val questions = dialogue.mapNotNull { it.optJSONObject("question") }
        assertEquals(listOf("skipped","pending"),questions.map { it.getString("decision") })
        assertEquals(refs.toString(),questions.last().getJSONArray("basisMessageIds").toString())
        assertEquals(card(next).id,questions.last().getLong("interactionId"))
        val audit = request.taskEvidence()
        assertEquals("六点半",audit.getJSONObject(1).getString("content"))
        assertEquals(source(current),audit.getJSONObject(1).getLong("messageId"))
        assertEquals(2,audit.getJSONObject(0).getJSONObject("content").getJSONArray("history")
            .let { items -> (0 until items.length()).count { items.getJSONObject(it).has("question") } })
        assertTrue(taskList().isEmpty())
    }

    @Test fun staleEvidenceReturnsEligibleSourcesBeforeSpendingAReview() = scenario {
        val p = posted(input("明天下午三点后取相机"),task("取相机","dueDate" to "2026-12-27","dueTime" to "15:30"))
        val before = card(p)
        val t = input("？",p.conversationId)
        val current = source(t)
        val old = source(p)
        val set = JSONObject().put("startDate","2026-12-27").put("startTime","15:00")
        val clear = JSONArray(listOf("dueDate","dueTime"))
        val invalid = calls(patch(p,set,0,"clear" to clear,"fieldOrigins" to origins(old,"dueDate","dueTime")))
        val valid = calls(patch(p,set,0,"clear" to clear,"clearSourceMessageId" to current))
        var n = 0
        var checks = 0
        val main = Model { _,h,_ ->
            when (++n) {
                1 -> invalid
                2 -> {
                    assertEquals(before,card(p))
                    assertEquals(0,checks)
                    val error = lastResult(h)
                    assertEquals("invalid_arguments",error.getString("code"))
                    assertEquals(JSONArray(listOf(current)).toString(),error.getJSONArray("eligibleMessageIds").toString())
                    assertFalse(error.getBoolean("saved"))
                    valid
                }
                else -> error("有效来源可直接进入语义复核")
            }
        }
        val verifier = Model { _,_,_ ->
            checks++
            say("""{"result":"supported"}""")
        }
        TurnLoop(turns,tools,main,writes,clock,answerReview=verifier).run(t.conversationId,t.id)
        assertEquals(1,checks)
        assertEquals(before.revision+1,card(p).revision)
        assertEquals("15:00",fields(p).getString("startTime"))
        assertTrue(fields(p).optString("dueTime").isBlank())
        assertTrue(taskList().isEmpty())
    }
}
