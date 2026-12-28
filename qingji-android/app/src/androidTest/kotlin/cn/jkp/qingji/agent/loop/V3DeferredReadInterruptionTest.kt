package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.recoverCaptures
import cn.jkp.qingji.agent.legacyV2Params
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.bindModel
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 还原联网补处理完成一次只读查询，尚未生成提案或给出答案的持久化边界。 */
class V3DeferredReadInterruptionTest : V3LoopFixture() {
    private val raw = "先查一下有没有取拍子的待办，没有就帮我加上取拍子"

    private suspend fun afterRead(): SessionTurn {
        val sent = input(raw)
        val paused = turns.defer(sent,"网络不可用")
        val resumed = turns.bindModel(paused,sent.model,sent.endpoint,JSONObject(sent.params!!))
        val read = persistQuery(resumed)
        assertEquals(1,read.roundCount)
        assertNotNull(read.captureId)
        assertTrue(rows(read).isEmpty())
        return read
    }

    private suspend fun persistQuery(turn: SessionTurn): SessionTurn {
        val query = call("query_tasks")
        val result = tools.prepare(query).run()
        assertFalse(result.has("error"))
        return turns.checkpoint(turn,"running",listOf(calls(query).message(),query.result(result)))
    }

    private suspend fun interruptWithMessage(turn: SessionTurn): SessionTurn {
        turns.checkpoint(input("聊点别的",turn.conversationId),"terminal")
        db.sessions.store.trimCache()
        return turns.turn(turn.conversationId,turn.id)
    }

    @Test fun firstReadAloneCannotCompleteAnOfflineRequest() = scenario {
        val read = afterRead()
        db.sessions.store.trimCache()
        val queued = turns.queue().first().singleOrNull()
        assertEquals(read.captureId,queued?.id)
        assertEquals(raw,queued?.rawText)
        assertTrue(taskList().isEmpty())
    }

    @Test fun newInputPausesTheOriginalAndNextRecoveryStillRequiresConfirmation() = scenario {
        val read = afterRead()
        val cid = read.conversationId
        val sent = JSONObject(read.params!!)
        val follow = input("另外查一下这周的餐费",cid)
        db.sessions.store.trimCache()
        val prior = turns.turn(cid,read.id)
        assertEquals(read.captureId,prior.deferredCaptureId)
        assertFalse(prior.abortRequested)
        assertEquals(read.createTime,prior.createTime)
        assertEquals(read.captureId,turns.queue().first().single().id)
        assertTrue(taskList().isEmpty())
        turns.checkpoint(follow,"terminal")
        strict = false
        val recovered = mutableListOf<Long>()
        recoverCaptures(turns) { row ->
            recovered += row.id
            val restarted = turns.bindModel(row,"second",row.endpoint,JSONObject(config()).put("autoEligible",true))
            val actual = JSONObject(restarted.params!!)
            assertEquals(sent.getLong("inputSeq"),actual.getLong("inputSeq"))
            assertEquals(sent.getString("zone"),actual.getString("zone"))
            assertFalse(actual.getBoolean("autoEligible"))
            val action = task("取拍子","explicit" to true,"fieldOrigins" to origins(source(restarted),"title"))
            val proposed = respond(restarted,calls(action)) { _,history,_ ->
                assertEquals(raw,history.getJSONObject(1).getString("content"))
                assertEquals(2,history.length())
                assertFalse(history.toString().contains("这周的餐费"))
            }
            assertTrue(proposed.detachedDraft)
            assertEquals("placed",rows(proposed).single().status)
        }
        assertEquals(listOf(read.id),recovered)
        assertTrue(taskList().isEmpty())
        assertTrue(turns.queue().first().isEmpty())
    }

    @Test fun explicitStopAfterReadCannotBeRecovered() = scenario {
        val read = afterRead()
        turns.interrupt(read.conversationId,read.id,false)
        db.sessions.store.trimCache()
        val prior = turns.turn(read.conversationId,read.id)
        assertTrue(prior.abortRequested)
        assertEquals("terminal",prior.status)
        assertTrue(turns.queue().first().isEmpty())
        recoverCaptures(turns) { error("已主动停止") }
        assertTrue(taskList().isEmpty())
    }

    @Test fun interruptedMultipleReadsKeepIdentityButExpireStaleResultsOnTheSameModel() = scenario {
        val read = persistQuery(afterRead())
        val old = V3Context(turns,read)
        val paused = interruptWithMessage(read)
        assertEquals(2,paused.roundCount)
        assertEquals(read.captureId,paused.deferredCaptureId)
        turns.interrupt(read.conversationId,read.id,true)
        assertEquals(paused,turns.turn(read.conversationId,read.id))
        val next = turns.bindModel(paused,read.model,read.endpoint,JSONObject(read.params!!))
        assertNull(old.request(JSONArray()))
        respond(next,say("可以再核实具体日期吗？")) { _,history,_ ->
            assertEquals(2,history.length())
            assertEquals(raw,history.getJSONObject(1).getString("content"))
        }
        assertEquals(2,messages(read).count { it.role=="tool" })
        assertTrue(turns.queue().first().isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun networkFailureAfterRetryRetainsTheSameCaptureThroughAnotherInterruption() = scenario {
        val read = afterRead()
        val paused = interruptWithMessage(read)
        val next = turns.bindModel(paused,read.model,read.endpoint,JSONObject(read.params!!))
        val failed = respond(next,Completion.Failure("offline","网络不可用"))
        assertEquals("waiting_user",failed.status)
        assertNull(failed.deferredCaptureId)
        val parked = interruptWithMessage(failed)
        assertEquals(read.captureId,parked.deferredCaptureId)
        assertEquals(read.captureId,turns.queue().first().single().id)
        val recovered = mutableListOf<Long>()
        recoverCaptures(turns) { row ->
            recovered += row.id
            turns.interrupt(row.conversationId,row.id,false)
        }
        assertEquals(listOf(read.id),recovered)
        assertTrue(turns.turn(read.conversationId,read.id).abortRequested)
        recoverCaptures(turns) { error("暂停后主动停止不得再次恢复") }
        assertTrue(turns.queue().first().isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun budgetPauseIsNotANetworkRetry() = scenario {
        val read = afterRead()
        val timed = respond(read,calls(call("query_tasks"))) { _,_,_ -> now+=180001L }
        assertEquals("waiting_user",timed.status)
        val paused = interruptWithMessage(timed)
        assertEquals(read.captureId,paused.deferredCaptureId)
        assertEquals(read.captureId,turns.queue().first().single().id)
        recoverCaptures(turns) { error("预算暂停应保留手动继续入口") }
        turns.interrupt(paused.conversationId,paused.id,false)
        assertTrue(turns.queue().first().isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun legacyCaptureKeepsItsOriginalRetryAndCheckpointContract() = scenario {
        val old = turns.start(raw,"fixture","https://example.invalid",legacyV2Params("fixture",65536L,"full"))
        val paused = turns.defer(old,"网络不可用")
        val resumed = turns.retry(paused,old.model,old.endpoint,JSONObject(paused.params!!))
        turns.interrupt(old.conversationId,old.id,true)
        val preserved = turns.turn(old.conversationId,old.id)
        assertEquals(resumed.captureId,preserved.deferredCaptureId)
        assertEquals(resumed.captureId,turns.queue().first().single().id)
        val retry = turns.retry(preserved,old.model,old.endpoint,JSONObject(preserved.params!!))
        val read = persistQuery(retry)
        assertTrue(turns.queue().first().isEmpty())
        turns.interrupt(read.conversationId,read.id,true)
        assertTrue(turns.turn(read.conversationId,read.id).abortRequested)
        recoverCaptures(turns) { error("旧协议已解析的调用不重放") }
    }

    @Test fun presentedOrSavedActionsNeverReturnToTheQueue() = scenario {
        for (save in listOf(false,true)) {
            val proposed = posted(afterRead(),task("取拍子"))
            if (save) submitNew(proposed)
            val follow = input("下一条消息",proposed.conversationId)
            turns.checkpoint(follow,"terminal")
            db.sessions.store.trimCache()
            assertEquals(if (save) "done" else "placed",rows(proposed).single().status)
            assertTrue(turns.queue().first().isEmpty())
            recoverCaptures(turns) { error("原提案已生成，不应重放") }
            assertEquals(if (save) 1 else 0,taskList().size)
        }
    }
}
