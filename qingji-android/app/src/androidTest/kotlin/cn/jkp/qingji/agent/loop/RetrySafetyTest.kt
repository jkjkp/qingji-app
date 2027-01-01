package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.retryOriginal
import cn.jkp.qingji.domain.interaction.DecisionStatus
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RetrySafetyTest : ConversationLoopFixture() {
    @Test fun suggestionCannotActAsAutomaticAuthorization() = scenario {
        strict=false
        val config=JSONObject(config()).put("inputSource","suggestion")
        val turn=input("买牛奶",config=config.toString())
        val ready=posted(turn,task("买牛奶","explicit" to true,"fieldOrigins" to origins(source(turn),"title")))
        assertFalse(JSONObject(ready.params!!).getBoolean("autoEligible"))
        assertTrue(taskList().isEmpty())
    }

    private suspend fun ask() = respond(input("晚饭提醒"),calls(call("ask_user","question" to "哪天？",
        "options" to JSONArray(listOf("今天","明天")))))

    @Test fun retryKeepsOptionIdentityAndCannotCreateANewUserMessage() = scenario {
        val q=ask()
        val answer=interactions.questions.answer(card(q),"option_2","model","https://example.invalid",config())
        val before=source(answer)
        val failed=turns.checkpoint(answer,"terminal",error="没有收到有效回复")
        db.sessions.store.trimCache()
        val again=turns.retryOriginal(failed)
        assertEquals(before,source(again))
        assertEquals(answer.id,again.id)
        assertFalse(JSONObject(again.params!!).getBoolean("autoEligible"))
        respond(again,say("明天几点？")) { _,history,_ ->
            val event=metadata(history).getJSONArray("currentInputs").getJSONObject(0).getJSONObject("event")
            assertEquals("option_2",event.getString("option_id"))
        }
        assertTrue(runCatching { turns.retryOriginal(failed) }.isFailure)
        assertEquals(1,messages(answer).count { it.role=="user" })
        assertTrue(taskList().isEmpty())
    }

    @Test fun lateRetryCannotReplayAfterAnotherInputOrAfterCommit() = scenario {
        val t=input("明天出门")
        val failed=turns.notSaved(t)
        val retry=turns.retryOriginal(failed)
        assertEquals(t.id,retry.id)
        val latest=turns.notSaved(retry)
        val next=posted(input("买牛奶",t.conversationId),task("买牛奶"))
        assertTrue(runCatching { turns.retryOriginal(latest) }.isFailure)
        submitNew(next)
        assertTrue(runCatching { turns.retryOriginal(turns.turn(next.conversationId,next.id)) }.isFailure)
        assertEquals(1,taskList().size)
    }

    @Test fun previousQuestionCanBeAnsweredDuringAnUnfinishedReadPause() = scenario {
        val q=ask()
        val lookup=input("还有哪些事情？",q.conversationId)
        val paused=respond(lookup,calls(call("query_tasks"))) { _,_,_ -> now+=180001 }
        assertNotNull(paused.lastError)
        val answered=interactions.questions.answer(card(q),"option_1","model","https://example.invalid",config())
        assertEquals(DecisionStatus.Answered,card(q).decisionStatus)
        assertEquals(answered,turns.latest(q.conversationId).first())
        assertTrue(turns.turn(lookup.conversationId,lookup.id).abortRequested)
        assertTrue(taskList().isEmpty())
    }

    @Test fun reviewSnapshotDoesNotTurnNewlinesIntoFieldsOrTranslateLiteralTitles() = scenario {
        val note="晚点再去\n截止时间  09:15\n标题  另一件事"
        val p=posted(input("记录"),task("expense","note" to note))
        suspend fun details()=JSONObject(card(p).definition).getJSONArray("items").getJSONObject(0)
            .getJSONArray("reviewFields").let { a -> List(a.length()) { a.getJSONObject(it) } }
        assertEquals("expense",details().single { it.optString("key")=="title" }.getString("text"))
        assertEquals(note,details().single { it.optString("key")=="note" }.getString("text"))
        assertFalse(details().any { it.optString("key")=="dueTime" })
        writes.revise(card(p),rows(p).single(),mapOf("title" to "false"))
        db.sessions.store.trimCache()
        assertEquals("false",details().single { it.optString("key")=="title" }.getString("text"))
        assertEquals(note,details().single { it.optString("key")=="note" }.getString("text"))
    }
}
