package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.InterruptedByMessage
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.recoverCaptures
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import cn.jkp.qingji.data.conversation.bindModel

class CaptureInterruptionTest : DraftFixture() {
    private val raw = "新增待办 取拍子"
    private val tools = ToolRegistry(writeTools())
    private val forbidden = Model { _,_,_ -> error("原文队列不应走聊天模型") }

    private suspend fun resumeCapture(): SessionTurn {
        val t = turns.defer(start(raw),"网络不可用")
        return turns.bindModel(t,t.model,t.endpoint,JSONObject(t.params!!))
    }

    private suspend fun interrupt(t: SessionTurn, byMessage: Boolean) = coroutineScope {
        val called = CompletableDeferred<Unit>()
        val waiting = Model { _,_,_ -> called.complete(Unit); awaitCancellation() }
        val job = async { TurnLoop(turns,tools,waiting,proposals,clock,forbidden).run(t.conversationId,t.id) }
        called.await()
        if (byMessage) job.cancel(InterruptedByMessage()) else job.cancel()
        job.join()
        db.sessions.store.trimCache()
        turns.turn(t.conversationId,t.id)
    }

    @Test fun newMessageKeepsOriginalCaptureForLaterRecovery() = scenario {
        val t = resumeCapture()
        val paused = interrupt(t,true)
        assertEquals(t.captureId,paused.deferredCaptureId)
        assertFalse(paused.abortRequested)
        val follow = start("聊点别的",t.conversationId)
        turns.checkpoint(follow,"terminal")
        val queued = turns.queue().first().single()
        assertEquals(raw,queued.rawText)
        assertEquals(t.captureId,queued.id)
        val recovered = mutableListOf<Long>()
        recoverCaptures(turns) { row ->
            recovered += row.id
            val next = turns.bindModel(row,row.model,row.endpoint,JSONObject(row.params!!))
            val capture = Model { _,_,_ -> Completion.Success("",listOf(call("取拍子")),"tool_calls") }
            TurnLoop(turns,tools,capture,proposals,clock,forbidden).run(next.conversationId,next.id)
        }
        assertEquals(listOf(t.id),recovered)
        assertEquals(1,proposals.pendingDrafts(t.conversationId).size)
        assertTrue(turns.queue().first().isEmpty())
        assertTrue(saved().isEmpty())
    }

    @Test fun explicitStopEndsQueueWithoutReplayingIt() = scenario {
        val end = interrupt(resumeCapture(),false)
        assertEquals("terminal",end.status)
        assertTrue(end.abortRequested)
        assertTrue(turns.queue().first().isEmpty())
        recoverCaptures(turns) { error("主动停止后禁止归纳") }
    }

    @Test fun interruptionBeforeModelStartsIsIdempotent() = scenario {
        val t = resumeCapture()
        repeat(2) { turns.interrupt(t.conversationId,t.id,true) }
        assertEquals(t.captureId,turns.turn(t.conversationId,t.id).deferredCaptureId)
        assertEquals(t.captureId,turns.queue().first().single().id)
    }

    @Test fun activeStopBeforeRetryNeverSchedulesAnotherAttempt() = scenario {
        val t = turns.defer(start(raw),"网络不可用")
        turns.interrupt(t.conversationId,t.id,true)
        assertEquals(t,turns.turn(t.conversationId,t.id))
        turns.interrupt(t.conversationId,t.id,false)
        assertTrue(turns.turn(t.conversationId,t.id).abortRequested)
        assertTrue(turns.queue().first().isEmpty())
    }

    @Test fun interruptNeverReturnsReviewedCaptureToQueue() = scenario {
        val t = resumeCapture()
        val a = place(t,call("取拍子"))
        turns.interrupt(t.conversationId,t.id,true)
        assertEquals(a,current(a))
        proposals.resolve(a.conversationId,requireNotNull(a.batchId),setOf(rows(a).single().id))
        turns.interrupt(t.conversationId,t.id,true)
        assertEquals(listOf("取拍子"),saved())
        assertEquals("done",rows(a).single().status)
        assertTrue(turns.queue().first().isEmpty())
        assertEquals(1,events(a).count { it.kind=="draft_receipt" })
    }
}
