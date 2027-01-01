package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.recoverCaptures
import cn.jkp.qingji.data.conversation.bindModel
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelSwitchTest : ConversationLoopFixture() {
    private val original = "明天帮我看看有没有要取的东西"

    private suspend fun pausedQuery(): SessionTurn {
        val turn=input(original)
        val paused=respond(turn,calls(call("query_tasks"))) { _,_,_ -> now+=180001 }
        assertEquals("waiting_user",paused.status)
        return requireNotNull(turns.decidePause(paused,true))
    }

    @Test fun changeModelStartsWithOnlyOriginalInputsAndDoesNotReenableAutomaticWrites() = scenario {
        val paused=pausedQuery()
        val initial=JSONObject(paused.params!!)
        val params=JSONObject(initial.toString()).put("provider","other").put("autoEligible",true)
            .put("inputSeq",0).put("zone","invalid")
        val next=turns.bindModel(paused,"other","https://other.invalid",params)
        db.sessions.store.trimCache()
        assertNull(TurnContext(turns,paused).request(JSONArray()))
        val actual=JSONObject(next.params!!)
        assertFalse(actual.getBoolean("autoEligible"))
        assertEquals(initial.getString("zone"),actual.getString("zone"))
        assertEquals(initial.getLong("inputSeq"),actual.getLong("inputSeq"))
        respond(next,calls(call("query_tasks")),say("目前没有查到。")) { index,h,_ ->
            assertEquals(original,h.getJSONObject(1).getString("content"))
            assertEquals(if (index==0) 2 else 4,h.length())
        }
        assertEquals(2,messages(next).count { it.role=="tool" })
        assertTrue(taskList().isEmpty())
    }

    @Test fun sameModelCanResumeClosedPairsButSwitchingBackCannotRestoreAnOlderLease() = scenario {
        val paused=pausedQuery()
        val same=turns.bindModel(paused,paused.model,paused.endpoint,JSONObject(paused.params!!))
        val old=TurnContext(turns,same)
        assertEquals(4,old.request(JSONArray())!!.length())
        val other=turns.bindModel(same,"other",same.endpoint,JSONObject(same.params!!))
        val back=turns.bindModel(other,paused.model,paused.endpoint,JSONObject(other.params!!))
        assertNull(old.request(JSONArray()))
        respond(back,say("可以先核对一下清单。")) { _,h,_ ->
            assertEquals(2,h.length())
            assertEquals(original,h.getJSONObject(1).getString("content"))
        }
    }

    @Test fun offlineSelectionKeepsItsOwnQuestionAndCannotSeeLaterInputAfterSwitch() = scenario {
        val choices=JSONArray(listOf("是","否"))
        val first=input("帮我记录一件事")
        val cid=first.conversationId
        respond(first,calls(call("ask_user","question" to "是提醒买牛奶吗？","options" to choices)))
        val second=input("还有一笔晚饭",cid)
        respond(second,calls(call("ask_user","question" to "晚饭已经付款了吗？","options" to choices)))
        val owner=card(first)
        val clicked=interactions.questions.answer(owner,"option_1","fixture","https://example.invalid",config())
        val offline=TurnLoop(turns,tools,Model { _,_,_->error("离线不能请求") },writes,clock,offline=true)
        assertNotNull(offline.run(cid,clicked.id).captureId)
        now+=60000
        respond(input("后来去取了拍子",cid),say("收到。"))
        db.sessions.store.trimCache()
        var recovered=0
        recoverCaptures(turns) { prior ->
            val next=turns.bindModel(prior,"changed",prior.endpoint,JSONObject(prior.params!!))
            respond(next,say("要几点提醒买牛奶？")) { _,h,_ ->
                val question=metadata(h).getJSONArray("recentQuestions").getJSONObject(0)
                assertEquals(owner.id,question.getLong("interactionId"))
                assertEquals("是提醒买牛奶吗？",question.getString("question"))
                assertEquals("option_1",question.getJSONObject("response").getString("option_id"))
                assertFalse(h.toString().contains("取了拍子"))
                assertEquals("是",h.getJSONObject(1).getString("content"))
                recovered++
            }
        }
        assertEquals(1,recovered)
        assertTrue(taskList().isEmpty())
    }

    @Test fun modelSelectionCannotRedirectAnAlreadyPlacedProposal() = scenario {
        val posted=posted(input("买书"),task("买书"))
        assertTrue(runCatching {
            turns.bindModel(posted,"other",posted.endpoint,JSONObject(posted.params!!))
        }.isFailure)
        assertEquals("placed",rows(posted).single().status)
        assertTrue(taskList().isEmpty())
    }
}
