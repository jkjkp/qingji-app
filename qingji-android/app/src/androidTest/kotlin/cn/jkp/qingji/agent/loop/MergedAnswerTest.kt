package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.QuestionResponse
import cn.jkp.qingji.data.conversation.checkQuestionResponse
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.task.ReminderPlan
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 连发只合并模型的处理范围。问卡必须指向一条真实原话，不能把最后一条补充当作回答。 */
class MergedAnswerTest : ConversationLoopFixture() {
    private suspend fun ask(cid: String? = null, prompt: String = "晚饭时几点提醒？") =
        respond(input("明天下午三点后取拍子，晚饭提醒",cid),calls(call("ask_user","question" to prompt)))

    private fun resolve(relation: JSONObject) = call("resolve_question").copy(arguments=relation.toString())

    @Test fun answerFollowedByTwoDetailsPersistsExactTimeAndIndependentSources() = scenario {
        val question = ask()
        val cid = question.conversationId
        val before = card(question)
        val original = source(question)
        val answer = source(input("六点半",cid))
        val extra = source(input("记得带上收据",cid))
        val current = input("只要提醒一次",cid)
        val latest = source(current)
        db.sessions.store.trimCache()
        val relation = link(before).put("sourceMessageId",answer)
        val plan = JSONObject().put("items",JSONArray().put(JSONObject()
            .put("anchor","fixed").put("at","2026-12-27T18:30")))
        val evidence = origins(original,"title","startDate","startTime")
            .put("reminderPlan",origins(answer,"reminderPlan").getJSONObject("reminderPlan"))
            .put("note",origins(extra,"note").getJSONObject("note"))
        respond(current,calls(task("取拍子","startDate" to "2026-12-27","startTime" to "15:00",
            "note" to "带上收据","reminderPlan" to plan,"fieldOrigins" to evidence,
            "responseTo" to relation))) { _,history,_ ->
            val inputs = metadata(history).getJSONArray("currentInputs")
            assertEquals(listOf(answer,extra,latest),List(inputs.length()) { inputs.getJSONObject(it).getLong("messageId") })
        }
        db.sessions.store.trimCache()
        val answered = card(question)
        assertEquals(before.messageId,answered.messageId)
        assertEquals(DecisionStatus.Answered,answered.decisionStatus)
        assertEquals(answer,answered.responseMessageId)
        assertEquals("六点半",JSONObject(answered.response!!).getString("text"))
        val proposal = JSONObject(rows(current).single().payload)
        val origins = proposal.getJSONObject("fieldOrigins")
        assertEquals(answer,origins.getJSONObject("reminderPlan").getLong("messageId"))
        assertEquals(extra,origins.getJSONObject("note").getLong("messageId"))
        val fields = proposal.getJSONObject("after")
        assertEquals("带上收据",fields.getString("note"))
        assertEquals("15:00",fields.getString("startTime"))
        assertEquals("2026-12-27T18:30",ReminderPlan.decode(fields.getString("reminderPlan")).items.single().at)
        assertTrue(taskList().isEmpty())
        respond(input("我刚才回答的是几点？",cid),say("六点半。")) { _,history,_ ->
            val fact = metadata(history).getJSONArray("recentQuestions").getJSONObject(0)
            assertEquals(answer,fact.getLong("responseMessageId"))
            assertEquals("六点半",fact.getJSONObject("response").getString("text"))
        }
    }

    @Test fun ambiguousSourceMustBeCorrectedBeforeLinking() = scenario {
        val question = ask()
        val old = card(question)
        val first = source(input("六点",question.conversationId))
        val current = input("补充一条备注",question.conversationId)
        respond(current,calls(resolve(link(old))),calls(resolve(link(old).put("sourceMessageId",first))),
            say("明白了。")) { n,history,_ ->
            if (n==1) assertEquals("invalid_arguments",lastResult(history).getString("code"))
            if (n==2) assertEquals("linked",lastResult(history).getString("status"))
        }
        db.sessions.store.trimCache()
        assertEquals(first,card(question).responseMessageId)
        assertTrue(taskList().isEmpty())
    }

    @Test fun oneAnswerCannotBeConsumedTwiceOrOverwrittenByLaterNote() = scenario {
        val first = ask()
        val second = ask(first.conversationId,"另外几点出发？")
        val untouched = card(second)
        val sourceId = source(input("晚饭六点半",first.conversationId))
        val latest = input("出发时间等会说",first.conversationId)
        val selected = link(card(first)).put("sourceMessageId",sourceId)
        respond(latest,calls(resolve(selected)),calls(resolve(link(untouched).put("sourceMessageId",sourceId))),
            say("好的。")) { n,history,_ ->
            if (n==1) assertEquals("linked",lastResult(history).getString("status"))
            if (n==2) assertTrue(lastResult(history).has("error"))
        }
        db.sessions.store.trimCache()
        val original = card(first)
        assertEquals(sourceId,original.responseMessageId)
        assertEquals(untouched,card(second))
        val other = input("取消",first.conversationId)
        respond(other,calls(resolve(link(original,"skipped").put("sourceMessageId",source(other)))),
            say("请核对。")) { n,h,_ -> if (n==1) assertTrue(lastResult(h).has("error")) }
        db.sessions.store.trimCache()
        assertEquals(original,card(first))
    }

    @Test fun secondMessageCanSkipOrSupersedeWithoutLosingTheFirst() = scenario {
        for (status in listOf(DecisionStatus.Skipped,DecisionStatus.Superseded)) {
            val question = ask()
            val first = input("去拿拍子",question.conversationId)
            val second = input(if (status==DecisionStatus.Skipped) "先跳过" else "换个话题",question.conversationId)
            val relation = link(card(question),status).put("sourceMessageId",source(second))
            respond(second,calls(resolve(relation)),say("好的。"))
            db.sessions.store.trimCache()
            assertEquals(status,card(question).decisionStatus)
            assertEquals(source(second),card(question).responseMessageId)
            assertEquals("去拿拍子",messages(first).single { it.role=="user" }.content)
        }
    }

    @Test fun currentSingleAnswerStillWorksWithoutSourceOrWithSameExplicitId() = scenario {
        val question = ask()
        val reply = input("六点半",question.conversationId)
        val old = card(question)
        respond(reply,calls(resolve(link(old))),calls(call("query_tasks",
            "responseTo" to link(old).put("sourceMessageId",source(reply)))),say("好的。")) { n,h,_ ->
            if (n==2) assertFalse(lastResult(h).has("error"))
        }
        db.sessions.store.trimCache()
        assertEquals(source(reply),card(question).responseMessageId)
        assertEquals(DecisionStatus.Answered,card(question).decisionStatus)
    }

    @Test fun staleForeignFutureAndMalformedSourcesCannotConsumeTheQuestion() = scenario {
        val question = ask()
        val cid = question.conversationId
        val old = card(question)
        val history = input("先看看",cid)
        respond(history,say("好的。"))
        val earlier = input("六点",cid)
        val latest = input("补充备注",cid)
        val foreign = input("另一个会话")
        val relation = link(old)
        val currentId = source(latest)
        val previousId = source(history)
        val firstId = source(earlier)
        turns.inspectSession(cid) { state ->
            fun reject(turn: SessionTurn, id: Any) {
                val failure = runCatching {
                    val raw = JSONObject(relation.toString()).put("sourceMessageId",id)
                    state.checkQuestionResponse(turn,QuestionResponse.read(raw))
                }.exceptionOrNull()
                assertTrue("不应接受来源 $id",failure is IllegalArgumentException)
            }
            reject(earlier,currentId)
            reject(foreign,firstId)
            for (id in listOf(previousId,old.messageId,currentId+1,0,-1,firstId+0.5,
                firstId.toString(),JSONObject.NULL,true)) reject(latest,id)
        }
        assertEquals(old,card(question))
        assertTrue(taskList().isEmpty())
    }
}
