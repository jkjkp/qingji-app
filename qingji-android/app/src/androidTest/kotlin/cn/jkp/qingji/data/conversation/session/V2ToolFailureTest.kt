package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.loop.CaptureModel
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class V2ToolFailureTest : V2DraftFixture() {
    private val registry = ToolRegistry(writeTools())
    private suspend fun run(t: SessionTurn, fallback: Model? = null, model: Model) =
        TurnLoop(turns,registry,model,proposals,clock,fallback).run(t.conversationId,t.id)
    private fun calls(vararg entries: ToolCall) = Completion.Success("",entries.toList(),"tool_calls")
    private val forbiddenFallback = Model { _,_,_ -> error("不可将当前请求重解释为新增") }

    private suspend fun noChange(t: SessionTurn) {
        assertTrue(proposals.ofTurn(t.conversationId,t.id).isEmpty())
        assertTrue(saved().isEmpty())
        assertFalse(turns.messages(t.conversationId).first().any { it.actionKey!=null })
    }

    @Test fun J011_serverFailureDuringLookupNeverFallsBackToInsert() = scenario {
        val t = start("查询去年去过哪些餐厅")
        val stopped = run(t,forbiddenFallback) { _,_,_ -> Completion.Failure("server_error","上游服务不可用") }
        assertNull(stopped.captureId)
        assertEquals("waiting_user",stopped.status)
        assertTrue(turns.queue().first().isEmpty())
        noChange(t)
    }

    @Test fun J012_unsupportedToolsOnlyExtractAnUnconfirmedNewItem() = scenario {
        val t = start("新建待办 寄包裹",config=JSONObject(params).put("support","none").toString())
        val capture = CaptureModel(Model { _,_,available ->
            assertEquals(0,available.length())
            Completion.Success("""[{"kind":"task","title":"寄包裹"}]""",emptyList(),"stop")
        },emptyList())
        val paused = run(t,capture) { _,_,_ -> error("当前模型不支持工具") }
        assertTrue(paused.detachedDraft)
        assertEquals("寄包裹",fields(cards.pending(t.conversationId).single()).getString("title"))
        assertTrue(saved().isEmpty())
    }

    @Test fun J013_timeoutKeepsTextButDoesNotWrite() = scenario {
        val raw = "新增待办 预约看房"
        val t = start(raw)
        val paused = run(t,forbiddenFallback) { _,_,_ -> Completion.Failure("timeout","等待首个响应超时") }
        assertEquals("waiting_user",paused.status)
        assertEquals(raw,turns.messages(t.conversationId).first().first { it.role=="user" }.content)
        noChange(t)
    }

    @Test fun J014_streamCutoffDiscardsEvenCompleteLookingArguments() = scenario {
        val t = start("列两件事")
        val stopped = run(t) { _,_,_ -> calls(call("甲"),call("乙")).copy(finishReason="length") }
        assertEquals("terminal",stopped.status)
        assertNotNull(stopped.lastError)
        noChange(t)
    }

    @Test fun J015_garbledToolArgumentsAreRejectedBeforeProposal() = scenario {
        val t = start("处理记录")
        val malformed = ToolCall("bad","propose_task","""{"title":"未结束"} extra""")
        run(t) { row,_,_ ->
            if (row.roundCount==0) calls(malformed) else Completion.Success("无法处理",emptyList(),"stop")
        }
        noChange(t)
        val bad = turns.messages(t.conversationId).first().single { it.toolCallId=="bad" }
        assertTrue(JSONObject(JSONObject(bad.payload!!).getString("content")).has("error"))
    }

    @Test fun J016_duplicateWriteCallsOnlyProduceOneReviewableItem() = scenario {
        val t = start("带相机")
        val single = call("带相机")
        run(t) { _,_,_ -> calls(single,single.copy(id="repeated")) }
        val a = cards.pending(t.conversationId).single()
        assertEquals("带相机",fields(a).getString("title"))
        val results = events(a).filter { it.role=="tool" }
        assertEquals(listOf(single.id,"repeated"),results.map { it.toolCallId })
        assertTrue(JSONObject(JSONObject(results.last().payload!!).getString("content")).has("error"))
        assertTrue(saved().isEmpty())
    }

    @Test fun J017_displayMixedWithBusinessIsRejected() = scenario {
        val t = start("处理一件事")
        val outcome = run(t) { _,_,_ -> calls(call("错误混用"),ToolCall("render","render_message","{}")) }
        assertEquals("terminal",outcome.status)
        noChange(t)
    }

    @Test fun J018_captureCannotInjectDelete() = scenario {
        val t = start("新增待办 买花",config=JSONObject(params).put("support","none").toString())
        val forbidden = CaptureModel(Model { _,_,_ ->
            Completion.Success("""[{"kind":"delete","id":5}]""",emptyList(),"stop")
        },emptyList())
        val stop = run(t,forbidden) { _,_,_ -> error("不得用普通工具") }
        assertNotNull(stop.lastError)
        noChange(t)
    }

    @Test fun J019_userStopWhileModelIsRunning() = scenario {
        val t = start("记录一个想法")
        val failure = runCatching {
            run(t) { _,_,_ -> throw CancellationException("用户停止") }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        val after = turns.turn(t.conversationId,t.id)
        assertEquals("terminal",after.status)
        assertTrue(after.abortRequested)
        noChange(t)
    }

    @Test fun J020_lateModelResultCannotReopenStoppedTurn() = scenario {
        val t = start("迟到响应")
        turns.checkpoint(t,"terminal",abort=true)
        rejected { place(t,call("迟到的写入")) }
        assertTrue(turns.turn(t.conversationId,t.id).abortRequested)
        assertTrue(cards.pending(t.conversationId).isEmpty())
        noChange(t)
    }
}
