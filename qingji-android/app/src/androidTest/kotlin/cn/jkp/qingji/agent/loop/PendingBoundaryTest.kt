package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.interaction.InteractionCoordinator
import cn.jkp.qingji.agent.interaction.InteractionOutcome
import cn.jkp.qingji.data.conversation.bindModel
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PendingBoundaryTest : ConversationLoopFixture() {
    private val coordinator=InteractionCoordinator(db,clock,writes)
    private val noRequest=Model { _,_,_-> error("未决引用不能进入独立归纳") }

    @Test fun pendingProposalAndNoToolsRetainTheEditForAnEquippedModel() = scenario {
        val original=posted(input("添加待办拿拍子"),task("拿拍子"))
        val cid=original.conversationId
        val edit=input("改到后天",cid,config("none"))
        val deferred=TurnLoop(turns,tools,noRequest,writes,clock,noRequest).run(cid,edit.id)
        assertNotNull(deferred.captureId)
        assertTrue(rows(edit).isEmpty())
        assertEquals(1,card(original).revision)
        db.sessions.store.trimCache()
        val retry=turns.bindModel(turns.turn(cid,edit.id),"fixture","https://example.invalid",JSONObject(config()))
        val revision=patch(original,JSONObject().put("startDate","2026-12-28"))
        respond(retry,calls(revision))
        assertEquals(2,card(original).revision)
        assertEquals("2026-12-28",fields(original).getString("startDate"))
        assertEquals(1,messages(edit).count { it.role=="user" })
        assertTrue(taskList().isEmpty())
    }

    @Test fun openQuestionAndNoToolsPreserveAnswerWithoutIssuingACapture() = scenario {
        val t=input("取拍子时提醒")
        respond(t,calls(call("ask_user","question" to "几点提醒？")))
        val a=input("六点半",t.conversationId,config("none"))
        val deferred=TurnLoop(turns,tools,noRequest,writes,clock,noRequest).run(a.conversationId,a.id)
        assertNotNull(deferred.captureId)
        assertEquals("pending",card(t).decisionStatus)
        assertTrue(rows(a).isEmpty() && taskList().isEmpty())
    }

    @Test fun invalidIdsAreNeverRoundedToTheNearestUserOrBusinessRecord() = scenario {
        val t=input("明天下午三点取拍子")
        val id=source(t)
        respond(t,calls(call("calculate_time","messageId" to (id+0.5),"days" to 1)),say("请核对。")) { n,h,_ ->
            if (n==1) assertTrue(lastResult(h).has("error"))
        }
        val versions=ReadVersions()
        val item=JSONObject().put("kind","TODO").put("id",1).put("version",7)
        versions.remember("query_tasks",JSONObject().put("items",org.json.JSONArray().put(item)))
        fun check(id: Any, version: Any) = versions.requireExisting("complete_task",
            JSONObject().put("id",id).put("expectedVersion",version))
        check(1,7)
        for ((key,version) in listOf(1.5 to 7,1 to 7.5,"1" to 7,1 to "7")) {
            assertThrows(IllegalArgumentException::class.java) { check(key,version) }
        }
        assertTrue(taskList().isEmpty())
    }

    private suspend fun paused(original: SessionTurn):SessionTurn {
        val q=input("还有哪些？",original.conversationId)
        return respond(q,calls(call("query_tasks"))) { _,_,_-> now+=180001 }.also {
            assertEquals("waiting_user",it.status)
            assertNotNull(it.lastError)
        }
    }

    @Test fun confirmOldProposalDuringReadPauseSavesExactlyOnce() = scenario {
        val original=posted(input("添加待办拿拍子"),task("拿拍子"))
        val card=card(original)
        val ids=setOf(rows(original).single().id)
        val read=paused(original)
        assertFalse(coordinator.confirm(card,ids) is InteractionOutcome.Failed)
        db.sessions.store.trimCache()
        assertTrue(turns.turn(read.conversationId,read.id).abortRequested)
        assertEquals("done",rows(original).single().status)
        assertEquals(InteractionOutcome.AlreadyHandled,coordinator.confirm(card,ids))
        assertEquals("拿拍子",taskList().single().title)
    }

    @Test fun runningOrInvalidAttemptDoesNotCloseTheOtherRequest() = scenario {
        val original=posted(input("买球"),task("买球"))
        val request=input("有哪些？",original.conversationId)
        val card=card(original)
        assertTrue(coordinator.cancel(card) is InteractionOutcome.Failed)
        assertEquals(request,turns.turn(request.conversationId,request.id))
        val read=respond(request,calls(call("query_tasks"))) { _,_,_-> now+=180001 }
        assertTrue(coordinator.confirm(card,emptySet()) is InteractionOutcome.Failed)
        assertEquals(read,turns.turn(read.conversationId,read.id))
        assertFalse(coordinator.cancel(card) is InteractionOutcome.Failed)
        assertEquals("cancelled",rows(original).single().status)
        assertTrue(turns.turn(read.conversationId,read.id).abortRequested)
        assertTrue(taskList().isEmpty())
    }
}
