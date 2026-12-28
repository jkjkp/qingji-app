package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.agent.loop.CaptureModel
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.TurnRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2FailureGuardTest : V2DraftFixture() {
    private val tools = ToolRegistry(writeTools())
    private val forbidden = Model { _,_,_ -> error("禁止把此请求交给其他归纳入口") }
    private val unsupported = JSONObject(params).put("support","none").toString()
    private fun calls(vararg rows: ToolCall) = Completion.Success("",rows.toList(),"tool_calls")
    private suspend fun execute(t: SessionTurn, model: Model = forbidden, fallback: Model = forbidden, offline: Boolean = false) =
        TurnLoop(turns,tools,model,proposals,clock,fallback,offline=offline).run(t.conversationId,t.id)

    private suspend fun untouched(t: SessionTurn) {
        assertTrue(proposals.ofTurn(t.conversationId,t.id).isEmpty())
        assertTrue(cards.byTurn(t.conversationId,t.id).isEmpty())
        assertTrue(saved().isEmpty())
    }

    @Test fun noToolQueryAndCorrectionStayOutOfCapture() = scenario {
        for (raw in listOf("查一下本月的支出","不是这笔，是咖啡那条","删除昨天加的提醒","把上次的金额改成三十")) {
            val t = execute(start(raw,config=unsupported))
            assertEquals("waiting_user",t.status)
            assertNull(t.captureId)
            assertTrue(turns.queue().first().isEmpty())
            untouched(t)
        }
    }

    @Test fun offlineAfterReadDoesNotRestartAsNewCapture() = scenario {
        val t = start("查一下上次的待办")
        val call = JSONObject().put("id","id").put("type","function").put("function",
            JSONObject().put("name","query_tasks").put("arguments","{}"))
        val ready = turns.checkpoint(t,"running",listOf(
            JSONObject().put("role","assistant").put("tool_calls",org.json.JSONArray().put(call)),
            JSONObject().put("role","tool").put("tool_call_id","id").put("content","{}")))
        val paused = execute(ready,offline=true)
        assertEquals("waiting_user",paused.status)
        assertEquals(ready.roundCount,paused.roundCount)
        assertTrue(turns.queue().first().isEmpty())
    }

    @Test fun fallbackCannotSmuggleDeletionOrCompletion() = scenario {
        for (name in listOf("propose_delete","complete_task")) {
            val t = start("新建待办 领包裹",config=unsupported)
            val id = tasks.create("原任务","")
            val args=JSONObject().put("id",id).apply { if (name=="propose_delete") put("kind","task") }
            val result = execute(t,fallback=Model { _,_,_ -> calls(ToolCall("a",name,args.toString())) })
            assertEquals("waiting_user",result.status)
            assertTrue(proposals.ofTurn(t.conversationId,t.id).isEmpty())
            assertNull(requireNotNull(tasks.findActive(id)).completedTime)
        }
    }

    @Test fun malformedCaptureIsRejectedAsAWhole() = scenario {
        val valid = """{"kind":"task","title":"领包裹"}"""
        for (raw in listOf("[$valid] extra","[$valid,{\"kind\":\"task\",\"id\":1,\"title\":\"篡改\"}]")) {
            val t = start("新建待办 领包裹",config=unsupported)
            val model = CaptureModel(Model { _,_,_ -> Completion.Success(raw,emptyList(),"stop") },emptyList())
            val stopped = execute(t,fallback=model)
            assertEquals("waiting_user",stopped.status)
            assertTrue(stopped.lastError!=null)
            untouched(t)
        }
    }

    @Test fun captureModelCannotCombineAnswerAndUndeclaredCall() = scenario {
        val t = start("建待办 买花",config=unsupported)
        val model = CaptureModel(Model { _,_,_ ->
            Completion.Success("""[{"kind":"task","title":"买花"}]""",listOf(call("另一个")),"stop")
        },emptyList())
        execute(t,fallback=model)
        untouched(t)
    }

    @Test fun rawFallbackCannotGrantAutomaticSave() = scenario {
        val t = start("新建待办 领包裹",config=unsupported)
        val model = Model { _,_,_ -> calls(ToolCall("ok","propose_task","""{"title":"领包裹","explicit":true}""")) }
        execute(t,fallback=model)
        val draft = cards.pending(t.conversationId).single()
        assertTrue(!fields(draft).optBoolean("explicit"))
        assertTrue(saved().isEmpty())
    }

    @Test fun duplicateOrBlankCallIdsDoNotCreateAnyDraft() = scenario {
        for (batch in listOf(calls(call("甲").copy(id="same"),call("乙").copy(id="same")),
            calls(call("甲").copy(id=" ")))) {
            val t = start("整理两个待办")
            val paused = execute(t,Model { _,_,_ -> batch })
            assertTrue(paused.lastError!=null)
            assertTrue(turns.messages(t.conversationId).first().none { it.role=="tool" })
            untouched(t)
        }
    }

    @Test fun mixedQuestionAndWriteCannotStartASecondOperation() = scenario {
        val t = start("整理两个待办")
        execute(t,Model { _,_,_ -> calls(ToolCall("q","ask_user","{}"),call("甲")) })
        untouched(t)
    }

    @Test fun finishReasonCannotAuthorizeIncompleteWrite() = scenario {
        val t = start("整理两个待办")
        execute(t,Model { _,_,_ -> calls(call("甲")).copy(finishReason="stop") })
        untouched(t)
    }

    @Test fun sameWriteWithDifferentExplicitFlagsIsOnlyOneProposal() = scenario {
        val t = start("整理清单")
        val one = call("准备文件")
        execute(t,Model { _,_,_ -> calls(one,one.copy(id="extra",arguments=
            """{"explicit":true,"title":"准备文件"}""")) })
        val card = cards.pending(t.conversationId).single()
        assertEquals(1,rows(card).size)
        assertEquals(2,events(card).count { it.role=="tool" })
        assertTrue(saved().isEmpty())
    }

    @Test fun queuedRetryNeverChangesServiceOrModel() = scenario {
        val t = execute(start("新增待办 把杯子带上"), offline=true)
        rejected { turns.retry(t,t.model,"https://other.invalid",JSONObject(t.params!!)) }
        rejected { turns.retry(t,"different",t.endpoint,JSONObject(t.params!!)) }
        rejected { turns.retry(t,t.model,t.endpoint,JSONObject(t.params!!).put("provider","other")) }
        assertEquals(t,turns.turn(t.conversationId,t.id))
        assertEquals(t.captureId,turns.queue().first().single().id)
    }

    @Test fun terminalCaptureCannotReenterAfterCancellation() = scenario {
        val queued = execute(start("新增待办 去开会"), offline=true)
        val t = turns.checkpoint(queued,"terminal",abort=true)
        rejected { turns.retry(t,t.model,t.endpoint,JSONObject(t.params!!)) }
        assertEquals(t,turns.turn(t.conversationId,t.id))
        assertTrue(turns.queue().first().isEmpty())
    }

    @Test fun duplicateRunAcrossRepositoriesDoesNotIssueTwoModelRequests() = scenario {
        val t = start("聊聊旅行")
        val waiting = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        var calls = 0
        val model = Model { _,_,_ ->
            calls++
            waiting.complete(Unit)
            done.await()
            Completion.Success("旅行愉快",emptyList(),"stop")
        }
        coroutineScope {
            val first = async { execute(t,model) }
            waiting.await()
            try {
                val competing = TurnLoop(TurnRepository(db,clock),tools,model,proposals,clock)
                withTimeout(3000) { competing.run(t.conversationId,t.id) }
            } finally {
                done.complete(Unit)
            }
            assertEquals("terminal",first.await().status)
        }
        assertEquals(1,calls)
        assertEquals(1,turns.messages(t.conversationId).first().count { it.role=="assistant" })
    }

    @Test fun waitingAskDoesNotReplayBeforeTheUserResponds() = scenario {
        val t = start("我想出门")
        val question = ToolCall("q","ask_user","""{"question":"去哪？","options":["公司","学校"]}""")
        val waiting = execute(t,Model { _,_,_ -> calls(question) })
        assertEquals("waiting_user",waiting.status)
        val before = turns.messages(t.conversationId).first()
        assertEquals(waiting,execute(waiting))
        assertEquals(before,turns.messages(t.conversationId).first())
    }

    @Test fun legacyDependentCaptureIsHeldUntilExplicitResume() = scenario {
        val request = "查一下去年去过的餐厅"
        val queued = turns.defer(start(request),"网络不可用")
        val held = execute(queued)
        assertNull(held.captureId)
        assertTrue(held.active)
        assertTrue(turns.queue().first().isEmpty())
        db.sessions.store.trimCache()
        val resumed = requireNotNull(turns.decidePause(held,true))
        val final = execute(resumed,Model { _,history,_ ->
            assertTrue(history.toString().contains(request))
            Completion.Success("待核对",emptyList(),"stop")
        })
        assertEquals("terminal",final.status)
        untouched(final)
    }

    @Test fun freeTextAnswerCannotBecomeAnIndependentCapture() = scenario {
        val t = start("我想出门")
        val question = ToolCall("q","ask_user","""{"question":"去哪？","options":["公司","学校"]}""")
        execute(t,Model { _,_,_ -> calls(question) })
        val paused = execute(start("图书馆",t.conversationId),offline=true)
        assertNull(paused.captureId)
        assertTrue(turns.queue().first().isEmpty())
        untouched(paused)
    }

    @Test fun answeredQuestionCannotReopenByChangingCallId() = scenario {
        val t = start("我想出门")
        val question = ToolCall("q","ask_user","""{"question":"去哪？","options":["公司","学校"]}""")
        execute(t,Model { _,_,_ -> calls(question) })
        val resumed = start("公司",t.conversationId)
        assertEquals(t.id,resumed.id)
        val end = execute(resumed,Model { _,_,_ -> calls(question.copy(id="next")) })
        assertEquals("terminal",end.status)
        assertTrue(cards.pending(t.conversationId).isEmpty())
    }

    @Test fun truncatedAnswerOrReusedWriteIdKeepsRealReceipt() = scenario {
        for (reason in listOf("length","tool_calls")) {
            val write = call("去图书馆")
            val card = place(start("先处理再查询"),write)
            val resumed = proposals.resolve(card.conversationId,requireNotNull(card.batchId),setOf(rows(card).single().id))
            var requests = 0
            val end = execute(resumed,Model { _,_,_ ->
                requests++
                if (reason=="length") Completion.Success("",emptyList(),reason)
                else calls(ToolCall(write.id,"query_tasks","{}"))
            })
            assertEquals(1,requests)
            assertEquals("terminal",end.status)
            assertEquals(1,events(card).count { it.toolCallId == write.id })
            assertTrue(events(card).last().content.orEmpty().contains("去图书馆"))
        }
    }
}
