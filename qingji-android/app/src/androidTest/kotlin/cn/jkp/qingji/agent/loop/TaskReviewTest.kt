package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 模型核对的是操作生效后的字段。文案通过与否不能替代时间条件的核对。 */
class TaskReviewTest : ConversationLoopFixture() {
    private val day = "2026-12-27"
    private val ok = say("""{"result":"supported"}""")
    private fun revise(issue: String) = say("""{"result":"revise","issue":"$issue"}""")

    private suspend fun evaluate(
        t: SessionTurn, first: Completion.Success, retry: Completion.Success,
        issue: String, failAgain: Boolean = false, rejectRetry: Boolean = false,
        review: (Int, JSONObject)->Unit,
    ): SessionTurn {
        var plans=0
        var reviews=0
        val model=Model { _,history,available ->
            when (++plans) {
                1 -> first
                2 -> {
                    assertEquals(1,reviews)
                    assertTrue(first.calls.single().name in available.functionNames())
                    assertTrue("不得在重试中携带被退回的自由文案", "无误无需核对" !in history.toString())
                    assertTrue(rows(t).isEmpty())
                    assertTrue(taskList().isEmpty())
                    retry
                }
                else -> error("最多一次重选，不得自动写或无限循环")
            }
        }
        val check=Model { _,history,tools ->
            assertEquals(0,tools.length())
            val packet=JSONObject(history.getJSONObject(1).getString("content"))
            val actions=packet.getJSONArray("taskProjection")
            assertEquals(1,actions.length())
            review(++reviews,actions.getJSONObject(0))
            if (reviews==1 || failAgain) revise(issue) else ok
        }
        val end=TurnLoop(turns,tools,model,writes,clock,answerReview=check).run(t.conversationId,t.id)
        assertEquals(2,plans)
        assertEquals(if (rejectRetry) 1 else 2,reviews)
        db.sessions.store.trimCache()
        assertFalse(messages(t).any { "无误无需核对" in it.content.orEmpty() || "无误无需核对" in it.payload.orEmpty() })
        assertTrue(taskList().isEmpty())
        assertTrue(entries().isEmpty())
        return end
    }

    @Test fun partialCorrectionShowsTheOldDeadlineToTheReviewerAndRepairsOnTheSameCard() = scenario {
        val original=posted(input("明天下午三点以后取相机"),task("取相机","dueDate" to day,"dueTime" to "15:30"))
        val card=card(original)
        val t=input("？",original.conversationId)
        val both=JSONObject().put("startDate",day).put("startTime","15:00")
        val wrong=patch(original,both,0,"feedback" to "无误无需核对")
        val good=patch(original,both,0,"clear" to JSONArray(listOf("dueDate","dueTime")),
            "fieldOrigins" to origins(source(t),"dueDate","dueTime"))
        evaluate(t,calls(wrong),calls(good),"deadline") { attempt, projection ->
            assertEquals("15:30",projection.getJSONObject("before").getString("dueTime"))
            val after=projection.getJSONObject("after")
            assertEquals("15:00",after.getString("startTime"))
            assertEquals(attempt==1,after.has("dueTime"))
        }
        assertEquals(card.messageId,card(original).messageId)
        assertEquals(card.revision+1,card(original).revision)
        assertEquals("15:00",fields(original).getString("startTime"))
        assertTrue(fields(original).optString("dueDate").isBlank())
        assertTrue(fields(original).optString("dueTime").isBlank())
    }

    @Test fun correctTheReminderAndKeepTheQuestionOpenUntilTheSecondProposalSucceeds() = scenario {
        strict=false
        val asked=respond(input("明天下午两点后去取书，饭后提醒"),calls(call("ask_user","question" to "饭后几点提醒？")))
        val q=card(asked)
        val t=input("晚上八点",asked.conversationId)
        val wrong=task("取书","startDate" to day,"startTime" to "14:00","note" to "饭后提醒",
            "question" to "无误无需核对","responseTo" to link(q))
        val reminders=JSONObject().put("items",JSONArray().put(JSONObject().put("anchor","fixed").put("at",day+"T20:00")))
        val good=task("取书","startDate" to day,"startTime" to "14:00","reminderPlan" to reminders,
            "responseTo" to link(q),"explicit" to true)
        evaluate(t,calls(wrong),calls(good),"reminder") { attempt,item ->
            val after=item.getJSONObject("after")
            assertEquals(attempt==1,after.has("note"))
            assertEquals(attempt==2,after.has("reminderPlan"))
        }
        assertEquals("answered",card(asked).decisionStatus)
        assertEquals("pending",card(t).decisionStatus)
        assertEquals("14:00",fields(t).getString("startTime"))
        assertTrue(fields(t).optString("note").isBlank())
    }

    @Test fun repeatedMismatchLeavesTheProposalAndItsRevisionUntouched() = scenario {
        val original=posted(input("明天下午以后办证"),task("办证","dueDate" to day,"dueTime" to "15:30"))
        val before=card(original)
        val t=input("这里不对",original.conversationId)
        val wrong=patch(original,JSONObject().put("startDate",day).put("startTime","13:00"))
        val end=evaluate(t,calls(wrong),calls(wrong),"deadline",failAgain=true) { _,_ -> }
        assertNotEquals("running",end.status)
        assertEquals(before,card(original))
        assertFalse(fields(original).has("startTime"))
    }

    @Test fun retryCannotSwitchFromAnEditToANewTaskOrCancellation() = scenario {
        for (cancel in listOf(true,false)) {
            val original=posted(input("明天四点后去取件"),task("取件","dueDate" to day,"dueTime" to "16:30"))
            val before=card(original)
            val t=input("时间不对",original.conversationId)
            val wrong=patch(original,JSONObject().put("startDate",day).put("startTime","16:00"))
            val retry=if (cancel) call("cancel_proposal","interactionId" to before.id,"revision" to before.revision)
                else task("取件","startDate" to day,"startTime" to "16:00")
            evaluate(t,calls(wrong),calls(retry),"deadline",rejectRetry=true) { _,_ -> }
            assertEquals(before,card(original))
            assertTrue(rows(t).isEmpty())
        }
    }

    private suspend fun regroupReminder(switchQuestion: Boolean) {
        strict = false
        val earlier = if (switchQuestion) respond(input("提醒我还书"),
            calls(call("ask_user","question" to "几点提醒还书？"))) else null
        val other = earlier?.let { card(it) }
        val ask = respond(input("明天去拿拍子，下午三点后，晚饭时间提醒。",earlier?.conversationId),
            calls(call("ask_user","question" to "晚饭时想几点收到提醒？")))
        val question = card(ask)
        val turn = input("六点半",ask.conversationId)
        val fixed = JSONObject().put("items",JSONArray().put(
            JSONObject().put("anchor","fixed").put("at",day+"T18:30")))
        val split = calls(
            task("拿拍子","startDate" to day,"startTime" to "15:00","responseTo" to link(question)),
            task("晚饭提醒","reminderPlan" to fixed),
        )
        val regrouped = calls(task("拿拍子","startDate" to day,"startTime" to "15:00",
            "reminderPlan" to fixed,"explicit" to true,"responseTo" to link(other ?: question)))
        var plans = 0
        var reviews = 0
        val model = Model { _,_,available ->
            when (++plans) {
                1 -> split
                2 -> {
                    assertEquals(1,reviews)
                    assertEquals(setOf("propose_task"),available.functionNames())
                    assertEquals(question,card(ask))
                    assertTrue(rows(turn).isEmpty())
                    assertTrue(taskList().isEmpty())
                    regrouped
                }
                else -> error("重组只允许一次，不能继续请求自动写入")
            }
        }
        val verifier = Model { _,history,available ->
            assertEquals(0,available.length())
            val packet = JSONObject(history.getJSONObject(1).getString("content"))
            val views = packet.getJSONArray("taskProjection")
            if (++reviews==1) {
                assertEquals(2,views.length())
                assertEquals("拿拍子",views.getJSONObject(0).getJSONObject("after").getString("title"))
                assertEquals("晚饭提醒",views.getJSONObject(1).getJSONObject("after").getString("title"))
                say("""{"result":"regroup"}""")
            } else {
                assertEquals(1,views.length())
                val after = views.getJSONObject(0).getJSONObject("after")
                assertEquals("15:00",after.getString("startTime"))
                assertEquals(day+"T18:30",after.getJSONObject("reminderPlan")
                    .getJSONArray("items").getJSONObject(0).getString("at"))
                ok
            }
        }
        val end = TurnLoop(turns,tools,model,writes,clock,answerReview=verifier).run(turn.conversationId,turn.id)
        db.sessions.store.trimCache()
        assertEquals(2,plans)
        assertTrue(taskList().isEmpty())
        if (earlier!=null) {
            assertEquals(1,reviews)
            assertEquals(other,card(earlier))
            assertEquals(question,card(ask))
            assertTrue(rows(turn).isEmpty())
            assertTrue(interactions.byTurn(turn.conversationId,turn.id).isEmpty())
            return
        }
        assertEquals(2,reviews)
        assertTrue(end.detachedDraft)
        assertEquals("answered",card(ask).decisionStatus)
        assertEquals(source(turn),card(ask).responseMessageId)
        assertEquals("pending",card(turn).decisionStatus)
        assertEquals("placed",rows(turn).single().status)
        val item = fields(turn)
        assertEquals("拿拍子",item.getString("title"))
        assertEquals(day,item.getString("startDate"))
        assertEquals("15:00",item.getString("startTime"))
        assertTrue(item.optString("dueDate").isBlank())
        assertTrue(item.optString("dueTime").isBlank())
        assertTrue(item.optString("note").isBlank())
        val reminders = JSONObject(item.getString("reminderPlan")).getJSONArray("items")
        assertEquals(1,reminders.length())
        assertEquals("fixed",reminders.getJSONObject(0).getString("anchor"))
        assertEquals(day+"T18:30",reminders.getJSONObject(0).getString("at"))
    }

    @Test fun regroupAttachesReminderToOneUncommittedTaskOnTheOriginalAnswer() = scenario {
        regroupReminder(switchQuestion=false)
    }

    @Test fun regroupCannotSwitchTheAnswerToAnotherPendingQuestion() = scenario {
        regroupReminder(switchQuestion=true)
    }
}
