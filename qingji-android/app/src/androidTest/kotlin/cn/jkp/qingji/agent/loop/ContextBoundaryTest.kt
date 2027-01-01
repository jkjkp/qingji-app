package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.recoverCaptures
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.bindModel
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ContextBoundaryTest : ConversationLoopFixture() {
    private val noModel=Model { _,_,_->error("不应请求模型") }
    private suspend fun run(turn: SessionTurn, vararg steps: Completion, verifier: Model?=null): SessionTurn {
        var i=0
        val model=Model { _,_,_->steps[i++] }
        val end=TurnLoop(turns,tools,model,writes,clock,answerReview=verifier).run(turn.conversationId,turn.id)
        assertEquals(steps.size,i)
        return end
    }

    @Test fun allNaturalLanguageGetsSameToolsEvenWhenItLooksLikeAButton() = scenario {
        var expected: Set<String>?=null
        for (text in listOf("取消","确定","？","我是不是该记一笔","不要新增","把代办改到明天","开始3点，结束7点")) {
            val turn=input(text)
            respond(turn,say("还需要了解哪些细节？")) { _,h,definitions ->
                assertEquals(text,h.getJSONObject(h.length()-1).getString("content"))
                val names=definitions.functionNames()
                if (expected==null) expected=names
                assertEquals(expected,names)
                assertTrue(names.containsAll(listOf("propose_edit","query_ledger","query_tasks","ask_user",
                    "search_conversation","get_conversation_context","calculate_time")))
                assertTrue(names.intersect(setOf("cancel_proposal","update_proposal","resolve_question")).isEmpty())
                assertFalse(names.contains("confirm"))
                assertTrue(fitsContextWindow(turn,AgentPrompt.system(turn,emptyList(),null),h,definitions))
            }
        }
        assertTrue(taskList().isEmpty())
    }

    @Test fun toolScopeTracksPendingCardKindsIndependentlyOfUserWording() = scenario {
        fun checkTools(tools: JSONArray, editing: Boolean, answering: Boolean) {
            val names=tools.functionNames()
            assertTrue("ask_user" in names && "propose_task" in names && "query_tasks" in names)
            assertEquals(editing, "update_proposal" in names)
            assertEquals(editing, "cancel_proposal" in names)
            assertEquals(answering, "resolve_question" in names)
            val functions=(0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function") }
            for (name in listOf("ask_user","propose_task")) {
                val keys=functions.single { it.getString("name")==name }.getJSONObject("parameters").getJSONObject("properties")
                assertEquals(answering,keys.has("responseTo"))
            }
            if (editing) {
                val patch=functions.single { it.getString("name")=="update_proposal" }.getJSONObject("parameters")
                assertTrue("changes" in patch.getJSONArray("required").toString())
                assertFalse(patch.getJSONObject("properties").has("set"))
                val item=patch.getJSONObject("properties").getJSONObject("changes").getJSONObject("items")
                assertTrue("proposalId" in item.getJSONArray("required").toString())
            }
        }
        val t=input("我再想想")
        val cid=t.conversationId
        respond(t,calls(call("ask_user","question" to "几点？"))) { _,_,d -> checkTools(d,false,false) }
        respond(input("我再想想",cid),calls(task("整理照片"))) { _,_,d -> checkTools(d,false,true) }
        respond(input("我再想想",cid),calls(call("resolve_question","interactionId" to card(t).id,
            "revision" to card(t).revision,"status" to "skipped")),say("好的。")) { n,_,d ->
            if(n==0) checkTools(d,true,true)
        }
        respond(input("我再想想",cid),say("好的。")) { _,_,d -> checkTools(d,true,false) }
        assertTrue(taskList().isEmpty())
    }

    @Test fun compactWindowRetainsAllBusinessCapabilitiesWithoutDroppingInput() = scenario {
        val params=JSONObject(config()).put("max",8192).toString()
        val turn=input("帮我核实刚才那个时间",config=params)
        respond(turn,say("需要核实哪个时间？")) { _,history,d ->
            assertTrue(d.functionNames().containsAll(tools.definitions().functionNames()))
            assertFalse("render_message" in d.functionNames())
            assertEquals("帮我核实刚才那个时间",history.getJSONObject(history.length()-1).getString("content"))
            val prompt=AgentPrompt.system(turn,listOf("餐饮","交通"),null)
            assertTrue("tool cost " + estimate(d.toString()),fitsContextWindow(turn,prompt,history,d))
        }
    }

    @Test fun duplicateTransportRetainsOriginalExactlyOnceAndRejectsReplacement() = scenario {
        val params=JSONObject(config()).put("clientMessageId","device-123").toString()
        val turn=input("原话\n第二行",config=params)
        assertEquals(turn,input("原话\n第二行",turn.conversationId,params))
        assertTrue(runCatching { input("替换",turn.conversationId,params) }.isFailure)
        assertEquals(1,messages(turn).size)
        assertEquals("原话\n第二行",messages(turn).single().content)
    }

    @Test fun continuousInputsShareContextButCannotAutomaticallyWrite() = scenario {
        strict=false
        val a=input("明天去拿拍子")
        val b=input("下午三点后",a.conversationId)
        val c=input("带上收据",a.conversationId)
        assertTrue(turns.turn(a.conversationId,a.id).abortRequested)
        assertTrue(turns.turn(b.conversationId,b.id).abortRequested)
        respond(c,calls(task("取拍","explicit" to true,"fieldOrigins" to origins(source(c),"title")))) { _,h,_ ->
            assertEquals(3,metadata(h).getJSONArray("currentInputs").length())
            assertEquals("明天去拿拍子",h.getJSONObject(1).getString("content"))
            assertEquals("带上收据",h.getJSONObject(3).getString("content"))
        }
        assertEquals("placed",rows(c).single().status)
        assertTrue(taskList().isEmpty())
    }

    @Test fun invalidMixedCallsHavePairedErrorsAndMayClarify() = scenario {
        val a=input("帮我看下，再决定")
        respond(a,calls(call("query_tasks"),task("未授权")),say("需要先查看哪一天？")) { n,h,_ ->
            if(n==1) for(i in h.length()-2 until h.length()) {
                val error=JSONObject(h.getJSONObject(i).getString("content"))
                assertEquals("rejected",error.getString("status"))
                assertFalse(error.getBoolean("saved"))
            }
        }
        assertTrue(rows(a).isEmpty())
    }

    @Test fun malformedCallsOnlyAllowOneCorrection() = scenario {
        val a=input("帮我记着")
        val duplicate=task("别重复")
        val invalid=calls(duplicate,duplicate)
        val end=respond(a,invalid,invalid)
        assertNotNull(end.lastError)
        assertTrue(rows(a).isEmpty())
        assertTrue(taskList().isEmpty())
    }

    @Test fun matchingTextCannotCreateASyntheticClickOrPretendToSave() = scenario {
        val first=posted(input("记着买球"),task("买球"))
        val turn=input("确认添加",first.conversationId)
        val invented=call("confirm","interactionId" to card(first).id)
        val end=respond(turn,calls(invented),say("请点原卡确认。"))
        assertEquals("terminal",end.status)
        assertEquals("placed",rows(first).single().status)
        assertTrue(taskList().isEmpty())
    }

    @Test fun selfApprovedWithoutSecondReviewNeverWrites() = scenario {
        strict=false
        val t=input("假如加一条收件会怎样")
        val first=task("收件","explicit" to true,"fieldOrigins" to origins(source(t),"title"))
        respond(t,calls(first),say("""{"agree":false}""")) { n,h,d ->
            if(n==1) {
                assertEquals(0,d.length())
                assertEquals("system",h.getJSONObject(0).getString("role"))
            }
        }
        assertTrue(taskList().isEmpty())
        assertEquals("placed",rows(t).single().status)
    }

    @Test fun autoAddRequiresExactCurrentEvidenceAndTwoSeparateJudgments() = scenario {
        strict=false
        val t=input("添加待办 收件")
        val first=task("收件","explicit" to true,"fieldOrigins" to origins(source(t),"title"))
        val result=respond(t,calls(first),say("""{"agree":true}"""))
        assertEquals("done",rows(t).single().status)
        assertEquals("收件",taskList().single().title)
        TurnLoop(turns,tools,noModel,writes,clock).run(result.conversationId,result.id)
        assertEquals(1,taskList().size)
    }

    @Test fun falseSuccessIsRejectedByReadOnlyCheckThenReasked() = scenario {
        val turn=input("明天给我提醒")
        var n=0
        val verifier=Model { _,_,capabilities ->
            assertEquals(0,capabilities.length())
            say(if(++n==1) """{"result":"unsupported"}""" else """{"result":"supported"}""")
        }
        run(turn,say("已经保存并会通知你。"),say("明天几点提醒？"),verifier=verifier)
        assertEquals(2,n)
        assertEquals(listOf("明天几点提醒？"),messages(turn).filter { it.role=="assistant" }.map { it.content })
        assertTrue(taskList().isEmpty())
    }

    @Test fun structuredMissedWriteGetsOnlyOneForcedReviewCandidate() = scenario {
        strict=false
        val turn=input("添加待办 取快递")
        var checks=0
        val missing=Model { _,history,_->
            val answer=JSONObject(history.getJSONObject(1).getString("content")).getString("answer")
            if (++checks==1) {
                assertEquals("好的",answer)
                say("""{"result":"missing","tool":"propose_task"}""")
            } else {
                assertTrue("propose_task" in answer)
                say("""{"result":"supported"}""")
            }
        }
        run(turn,say("好的"),calls(task("取快递","explicit" to true,"fieldOrigins" to origins(source(turn),"title"))),verifier=missing)
        assertEquals(2,checks)
        assertEquals("placed",rows(turn).single().status)
        assertTrue(taskList().isEmpty())
    }

    @Test fun failedRepairCannotReenterOnRestartOrExposeTheClaim() = scenario {
        val turn=input("加个任务")
        val display=call("render_message","version" to 1,"unfulfilledAdd" to "propose_task","blocks" to JSONArray())
        val end=respond(turn,calls(display),say("已办妥")) { n,_,d ->
            if(n==1) assertEquals(setOf("propose_task"),d.functionNames())
        }
        assertEquals("terminal",end.status)
        assertTrue(messages(turn).last().payload!!.contains("retryWrite"))
        assertFalse(messages(turn).any { it.content=="已办妥" })
        TurnLoop(turns,tools,noModel,writes,clock).run(turn.conversationId,turn.id)
        assertTrue(taskList().isEmpty())
    }

    @Test fun noToolsCaptureReceivesContextButNeverExecutes() = scenario {
        strict=false
        val a=input("明早买书",config=config("none"))
        val adapter=CaptureModel(Model { _,history,capabilities ->
            assertEquals(0,capabilities.length())
            assertTrue(history.toString().contains("currentInputs"))
            say("""[{"kind":"task","title":"买书","explicit":true}]""")
        },emptyList())
        val result=TurnLoop(turns,tools,noModel,writes,clock,adapter).run(a.conversationId,a.id)
        assertTrue(result.detachedDraft)
        assertTrue(taskList().isEmpty())
    }

    @Test fun offlineTwoRowsKeepTheSameIdentitiesAndNeverBorrowAFutureInput() = scenario {
        val offline=TurnLoop(turns,tools,noModel,writes,clock,offline=true)
        val a=input("明天去拿拍子"); val cid=a.conversationId
        val first=offline.run(cid,a.id)
        now+=60000
        val b=input("不是这个，换另一个",cid)
        val second=offline.run(cid,b.id)
        assertNotNull(first.captureId)
        assertNotEquals(first.captureId,second.captureId)
        assertEquals(2,turns.queue().first().size)
        val seen=mutableListOf<Long>()
        db.sessions.store.trimCache()
        recoverCaptures(turns) { prior ->
            val ready=turns.bindModel(prior,prior.model,prior.endpoint,JSONObject(prior.params!!))
            seen+=ready.id
            respond(ready,say("想改哪一条？")) { _,h,_ ->
                if (ready.id==first.id) assertFalse(h.toString().contains("换另一个"))
            }
        }
        assertEquals(listOf(first.id,second.id),seen)
        assertTrue(taskList().isEmpty())
        assertTrue(ideaList().isEmpty())
        assertTrue(turns.queue().first().isEmpty())
    }

    @Test fun softBudgetStopsBeforeNextCallAndKeepsProgress() = scenario {
        val t=input("核实所有任务")
        val end=respond(t,calls(call("query_tasks"))) { _,_,_-> now+=180001 }
        assertEquals("waiting_user",end.status)
        assertNotNull(end.lastError)
        assertNotNull(end.noProgressSignature)
        assertTrue(rows(t).isEmpty())
    }

    @Test fun exactMessageDateSurvivesMidnightAndToolError() = scenario {
        val t=input("明天三点")
        now=millis("2026-12-27T00:02")
        val valid=call("calculate_time","messageId" to source(t),"days" to 1,"time" to "15:00")
        val invalid=call("calculate_time","messageId" to 9999)
        respond(t,calls(invalid),calls(valid),say("明天下午三点。")) { n,h,_ ->
            if (n==1) assertTrue(lastResult(h).has("error"))
            if (n==2) assertEquals("2026-12-27",lastResult(h).getString("date"))
        }
    }
}
