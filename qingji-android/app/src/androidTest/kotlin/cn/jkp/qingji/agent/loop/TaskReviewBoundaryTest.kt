package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 复核服务无结果时，不能因模型同时提供了可选文案而跳过对待办条件的检查。 */
class TaskReviewBoundaryTest : ConversationLoopFixture() {
    private val day = "2026-12-27"
    private val timeout = Completion.Failure("timeout","核对请求超时")
    private val malformed = say("""{"result":"revise","issue":"deadline","reason":"额外字段"}""")

    private suspend fun checkOnce(
        turn: SessionTurn, action: ToolCall, verdict: Completion, inspect: (JSONObject) -> Unit,
    ) {
        var requests = 0
        var checks = 0
        val main = Model { _,_,_ ->
            check(++requests==1)
            calls(action)
        }
        val reviewer = Model { _,history,available ->
            assertEquals(0,available.length())
            val packet = JSONObject(history.getJSONObject(1).getString("content"))
            inspect(packet.getJSONArray("taskProjection").getJSONObject(0))
            checks++
            verdict
        }
        TurnLoop(turns,tools,main,writes,clock,answerReview=reviewer).run(turn.conversationId,turn.id)
        db.sessions.store.trimCache()
        assertEquals(1,requests)
        assertEquals(1,checks)
        assertTrue(taskList().isEmpty())
    }

    private suspend fun questionMark(verdict: Completion, feedback: Boolean) {
        val original = posted(input("明天下午三点后拿拍子"),task("拿拍子","dueDate" to day,"dueTime" to "15:30"))
        val before = card(original)
        val prior = rows(original)
        val turn = input("？",original.conversationId)
        val change = JSONObject().put("proposalId",prior.single().id)
            .put("set",JSONObject().put("startDate",day).put("startTime","15:00"))
        val args = JSONObject().put("interactionId",before.id).put("revision",before.revision)
            .put("changes",JSONArray().put(change))
        if (feedback) args.put("feedback","这次按三点后可取调整。")
        val action = call("update_proposal").copy(arguments=args.toString())
        checkOnce(turn,action,verdict) { view ->
            assertEquals("15:30",view.getJSONObject("before").getString("dueTime"))
            assertEquals("15:30",view.getJSONObject("after").getString("dueTime"))
            assertEquals("15:00",view.getJSONObject("after").getString("startTime"))
        }
        assertEquals("复核不可用不能更新原卡版本",before.revision,card(original).revision)
        assertEquals(before,card(original))
        assertEquals(prior,rows(original))
        assertTrue(rows(turn).isEmpty())
    }

    @Test fun unavailableReviewWithFeedbackMustNotApplyAnUnverifiedTimePatch() = scenario {
        questionMark(timeout,true)
    }

    @Test fun malformedRevisionWithFeedbackCannotApproveTheOriginalPatch() = scenario {
        questionMark(malformed,true)
    }

    @Test fun unavailableReviewWithoutFeedbackAlsoLeavesTheOriginalCardIntact() = scenario {
        questionMark(timeout,false)
    }

    private suspend fun readd(verdict: Completion) {
        fun dinner() = calls(call("ask_user","question" to "晚饭时想几点收到提醒？"))
        val old = respond(input("明天去拿拍子，下午三点后，晚饭时间提醒。"),dinner())
        interactions.questions.skip(card(old))
        val skipped = card(old)
        val again = respond(input("重新添加一下\n晚饭时间提醒",old.conversationId),dinner())
        val pending = card(again)
        val turn = input("六点半",again.conversationId)
        val reminder = JSONObject().put("anchor","fixed").put("at",day+"T18:30")
        val action = task("晚饭提醒","question" to "六点半提醒，可以吗？",
            "reminderPlan" to JSONObject().put("items",JSONArray().put(reminder)),"responseTo" to link(pending))
        checkOnce(turn,action,verdict) { view ->
            val after = view.getJSONObject("after")
            assertEquals("晚饭提醒",after.getString("title"))
            assertFalse(after.has("startDate"))
            assertFalse(after.has("startTime"))
            assertEquals(day+"T18:30",after.getJSONObject("reminderPlan").getJSONArray("items")
                .getJSONObject(0).getString("at"))
        }
        assertTrue("未核实事项和取件条件，不能产生新卡",rows(turn).isEmpty())
        assertEquals(skipped,card(old))
        assertEquals(pending,card(again))
    }

    @Test fun unansweredReviewWithQuestionCannotPublishAnIncompleteReaddition() = scenario {
        readd(timeout)
    }

    @Test fun malformedReviewWithQuestionCannotConsumeTheReminderAnswer() = scenario {
        readd(say("复核没有提供规定的 JSON"))
    }

    @Test fun missingDateCannotBypassBusinessValidationWhenProjectionIsUnavailable() = scenario {
        val original = posted(input("明天拿拍子"),task("拿拍子"))
        val before = card(original)
        val prior = rows(original)
        val turn = input("三点以后",original.conversationId)
        val broken = calls(patch(original,JSONObject().put("startTime","15:00")))
        var attempts = 0
        val main = Model { _,history,_ ->
            if (++attempts==1) {
                assertNull(broken.taskProjection(history))
                broken
            } else {
                check(attempts==2)
                assertTrue(lastResult(history).has("error"))
                say("暂时没有调整时间。")
            }
        }
        val verifier = Model { _,_,_ -> say("""{"result":"supported"}""") }
        TurnLoop(turns,tools,main,writes,clock,answerReview=verifier).run(turn.conversationId,turn.id)
        db.sessions.store.trimCache()
        assertEquals(before,card(original))
        assertEquals(prior,rows(original))
        assertTrue(taskList().isEmpty())
    }

    @Test fun editingASavedTaskCannotUseAnOptionalQuestionToBypassAnUnavailableReview() = scenario {
        timed()
        val before = taskList().single()
        val turn = input("把取拍子改到明天下午四点开始")
        var plans = 0
        var reviews = 0
        val main = Model { _,history,_ ->
            when (++plans) {
                1 -> calls(call("query_tasks","keyword" to "拍子"))
                2 -> {
                    val row = lastResult(history).getJSONArray("items").getJSONObject(0)
                    calls(edit(row.getLong("id"),"expectedVersion" to row.getLong("version"),
                        "startTime" to "17:00","question" to "按这个时间修改吗？"))
                }
                else -> error("不可再次提交未经核实的修改")
            }
        }
        val verifier = Model { _,_,_ -> reviews++; timeout }
        TurnLoop(turns,tools,main,writes,clock,answerReview=verifier).run(turn.conversationId,turn.id)
        db.sessions.store.trimCache()
        assertEquals(2,plans)
        assertEquals(1,reviews)
        assertEquals(before,taskList().single())
        assertTrue("业务版本正确不代表拟改时间已经核实",rows(turn).isEmpty())
    }

    @Test fun successfulReadEndsProtocolCorrectionAndDoesNotConsumeTaskRevision() = scenario {
        val turn = input("查一下明天有没有取拍子的待办，没有就加上，三点后能取。")
        val wrong = calls(task("取拍子","dueDate" to day,"dueTime" to "15:30"))
        val right = calls(task("取拍子","startDate" to day,"startTime" to "15:00"))
        var plans = 0
        var reviews = 0
        var lastRoleAfterRead: String? = null
        val main = Model { _,history,_ ->
            when (++plans) {
                1 -> say("")
                2 -> calls(call("query_tasks","keyword" to "拍子"))
                3 -> {
                    lastRoleAfterRead = history.getJSONObject(history.length()-1).getString("role")
                    wrong
                }
                4 -> right
                else -> error("只允许一次协议修正和一次条件修订")
            }
        }
        val verifier = Model { _,history,_ ->
            val projection = JSONObject(history.getJSONObject(1).getString("content")).getJSONArray("taskProjection")
            val after = projection.getJSONObject(0).getJSONObject("after")
            if (++reviews==1) {
                assertEquals("15:30",after.getString("dueTime"))
                say("""{"result":"revise","issue":"deadline"}""")
            } else {
                assertEquals("15:00",after.getString("startTime"))
                say("""{"result":"supported"}""")
            }
        }
        val end = TurnLoop(turns,tools,main,writes,clock,answerReview=verifier).run(turn.conversationId,turn.id)
        assertEquals("旧的格式纠错提示不能继续附加在成功读取之后","tool",lastRoleAfterRead)
        assertEquals(4,plans)
        assertEquals(2,reviews)
        assertTrue(end.detachedDraft)
        assertEquals("15:00",fields(turn).getString("startTime"))
        assertTrue(fields(turn).optString("dueDate").isBlank())
        assertTrue(taskList().isEmpty())
    }

    private suspend fun reviseLinkedTask(explicitFirst: Boolean, changeSource: Boolean = false) {
        val asked = respond(input("明天下午三点后取拍子，晚饭时提醒"),
            calls(call("ask_user","question" to "晚饭时想几点收到提醒？")))
        val original = card(asked)
        val other = if (changeSource) source(input("明天",asked.conversationId)) else null
        val turn = input("六点半",asked.conversationId)
        val id = source(turn)
        val first = link(original).put("sourceMessageId",if (explicitFirst) id else null)
        val next = link(original).put("sourceMessageId",other ?: id.takeUnless { explicitFirst })
        val fixed = JSONObject().put("items",JSONArray().put(JSONObject().put("anchor","fixed").put("at",day+"T18:30")))
        val wrong = task("取拍子","dueDate" to day,"dueTime" to "15:30","reminderPlan" to fixed,"responseTo" to first)
        val right = task("取拍子","startDate" to day,"startTime" to "15:00","reminderPlan" to fixed,"responseTo" to next)
        var plans = 0
        var reviews = 0
        val main = Model { _,_,_ ->
            check(++plans<=2)
            calls(if (plans==1) wrong else right)
        }
        val verifier = Model { _,_,_ ->
            if (++reviews==1) say("""{"result":"revise","issue":"deadline"}""")
            else say("""{"result":"supported"}""")
        }
        val end = TurnLoop(turns,tools,main,writes,clock,answerReview=verifier).run(turn.conversationId,turn.id)
        db.sessions.store.trimCache()
        assertEquals(2,plans)
        assertTrue(taskList().isEmpty())
        if (changeSource) {
            assertEquals(original,card(asked))
            assertTrue(rows(turn).isEmpty())
        } else {
            assertEquals(2,reviews)
            assertTrue(end.detachedDraft)
            assertEquals(id,card(asked).responseMessageId)
            assertEquals("answered",card(asked).decisionStatus)
            assertEquals("15:00",fields(turn).getString("startTime"))
            assertTrue(fields(turn).optString("dueTime").isBlank())
        }
    }

    @Test fun soleImplicitAnswerAndExplicitCurrentMessageAreEquivalent() = scenario {
        reviseLinkedTask(explicitFirst=false)
    }

    @Test fun soleExplicitAnswerCanOmitItsRedundantIdWhenCorrecting() = scenario {
        reviseLinkedTask(explicitFirst=true)
    }

    @Test fun correctionCannotSwitchBetweenTwoRealInputsInTheSameRequest() = scenario {
        reviseLinkedTask(explicitFirst=true,changeSource=true)
    }

    @Test fun invalidFeedbackVerdictCannotApproveThePatch() = scenario {
        questionMark(say("""{"result":"missing","tool":"propose_task"}"""),true)
    }

    @Test fun blankOrNonTextFeedbackDoesNotMakeTheActionOptional() = scenario {
        val t = posted(input("明天取件"),task("取件"))
        val follow = input("改到下午三点",t.conversationId)
        val h = TurnContext(turns,follow).request(JSONArray())!!
        for (raw in listOf(JSONObject.NULL,42,"  ")) {
            val reply = calls(patch(t,JSONObject().put("startDate",day),0,"feedback" to raw))
            assertFalse(reply.reviewText(h)!!.optional)
        }
    }

    @Test fun readingMoreFactsDoesNotRenewAnExhaustedAnswerRetry() = scenario {
        val t = input("看看今天的事项。")
        var n = 0
        val main = Model { _,_,_ ->
            when (++n) {
                1,3 -> say("都已经完成了。")
                2 -> calls(call("query_tasks","keyword" to "取件"))
                else -> error("不得再次重答")
            }
        }
        val verifier = Model { _,_,_ -> say("""{"result":"unsupported"}""") }
        val end = TurnLoop(turns,tools,main,writes,clock,answerReview=verifier).run(t.conversationId,t.id)
        assertEquals(3,n)
        assertEquals("waiting_user",end.status)
    }

    @Test fun aTaskRetryCannotAddAnUnreviewedIdeaFromTheSameCard() = scenario {
        val t = posted(input("明天取件，另记想法"),task("取件"),idea("便携箱"))
        val follow = input("取件改上午",t.conversationId)
        val h = TurnContext(turns,follow).request(JSONArray())!!
        val rows = rows(t)
        val edits = JSONArray().put(JSONObject().put("proposalId",rows[0].id).put("set",JSONObject().put("startDate",day)))
        fun change() = calls(call("update_proposal","interactionId" to metadata(h).getJSONArray("recentSubjects")
            .getJSONObject(0).getLong("interactionId"),"revision" to 1,"changes" to edits))
        val first = change()
        val scope = requireNotNull(TaskRetry.of(first,first.taskProjection(h),h))
        edits.put(JSONObject().put("proposalId",rows[1].id).put("set",JSONObject().put("content","替换")))
        val retry = change()
        assertNotEquals(scope,TaskRetry.of(retry,retry.taskProjection(h),h))
    }
}
