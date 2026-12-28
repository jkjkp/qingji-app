package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.task.TaskRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class TitleReviewTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val writes = ProposalRepository(db)
    private val ledger = LedgerRepository(db)
    private val category by lazy { runBlocking { ledger.addCategory("家用") } }
    private val tools = ToolRegistry(readTools(TaskRepository(db),ledger,SearchRepository(db))+writeTools())
    private val local = Model { _,_,_ -> error("核实不应依赖网络") }
    private val claim = "我逐条核对过了，全部 27 笔都有标题。"
    private val all = "请补齐所有账目的空标题"
    private suspend fun add(note: String, title: String = "", id: Long? = null) =
        ledger.save(id, LedgerInput("expense",false,"10.35",category,note,1750000000039L,title))
    private suspend fun start(text: String,cid: String?=null, structured: Boolean=false) =
        repo.start(text,"fixed","https://example.invalid",JSONObject().put("structured",structured).toString(),cid)
    private suspend fun run(turn: SessionTurn, model: Model=local) =
        TurnLoop(repo,tools,model,writes,offline=model===local).run(turn.conversationId,turn.id)
    private suspend fun last(t: SessionTurn) = repo.messages(t.conversationId).first().last().content.orEmpty()
    private suspend fun cards(t: SessionTurn) = writes.ofTurn(t.conversationId,t.id)
    @After fun close() { db.close() }

    @Test fun e02e03UnsupportedClaimsAndAmbiguousScope() = runBlocking {
        val t = run(start("查询"),Model { _,_,_ -> Completion.Success(claim,emptyList(),"stop") })
        assertFalse(last(t).contains(claim))
        val ask = run(start("原来的，备注，没有标题的也要加一下"))
        assertEquals("waiting_user",ask.status)
        val row = repo.messages(ask.conversationId).first().last()
        val call = JSONObject(row.payload!!).getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("ask_user",call.getJSONObject("function").getString("name"))
        val answered = repo.start("全部历史","fixed","https://example.invalid","{}",ask.conversationId)
        assertTrue(last(run(answered)).contains("没有匹配"))
    }

    @Test fun e04SummaryDoesNotAuthorizeDisplayOrOrdinaryAnswer() = runBlocking {
        repeat(27) { add("车票",if (it==0) "" else "车票") }
        for (structured in listOf(false,true)) {
            var called = 0
            val row = start("帮我查看一下账目",structured=structured)
            run(row, Model { _,history,_ ->
                if (called++==0) Completion.Success("",listOf(ToolCall("q","query_ledger","""{"scope":"all"}""")),"tool_calls")
                else {
                    val result = JSONObject(history.getJSONObject(history.length()-1).getString("content"))
                    assertEquals("summary",result.getString("coverage"))
                    val payload = """{"version":1,"blocks":[{"type":"text","style":"body","parts":[{"text":"$claim"}]}]}"""
                    if (structured) Completion.Success("",listOf(ToolCall("r","render_message",payload)),"tool_calls")
                    else Completion.Success(claim,emptyList(),"stop")
                }
            })
            assertEquals(2,called)
            assertTrue(repo.messages(row.conversationId).first().none { it.payload.orEmpty().contains(claim) })
            assertTrue(last(row).contains("尚未核实"))
        }
    }

    @Test fun reviewBatchSelectionRecheckAndUndo() = runBlocking {
        val a = add("缴费")
        val b = add("车票，去学校")
        val c = add("")
        val kept = add("缴费","缴费")
        val old = requireNotNull(ledger.findEntry(b))
        val row = run(start(all))
        val cid = row.conversationId
        assertEquals("waiting_user",row.status)
        val draft = cards(row)
        assertEquals(setOf(a,b,c),draft.map { it.targetId }.toSet())
        val item = draft.single { it.targetId==b }
        assertEquals("车票",JSONObject(item.payload).getJSONObject("after").getString("title"))
        assertTrue(runCatching { writes.revise(item,mapOf("note" to "不能改")) }.isFailure)
        writes.revise(item,mapOf("title" to "路费"))
        val batch = requireNotNull(item.batchId)
        val confirmed = writes.resolve(cid,batch,setOf(item.id))
        run(confirmed)
        assertTrue(last(row).contains("还") && last(row).contains("2 笔缺标题"))
        val after = requireNotNull(ledger.findEntry(b))
        assertEquals(old.copy(title="路费",updateTime=after.updateTime),after)
        assertNull(ledger.findEntry(a)?.title)
        assertNull(ledger.findEntry(c)?.title)
        assertEquals("缴费",ledger.findEntry(kept)?.title)
        writes.resolve(cid,batch,setOf(item.id))
        assertEquals(after,ledger.findEntry(b))
        add("缴费","新的标题",a)
        for (q in listOf("你再确认下","其他的呢","你确定，每一条数据的标题都存在？")) {
            val answer = last(run(start(q,cid)))
            assertTrue(answer,answer.contains("1 笔缺标题"))
        }
        writes.undo(cid,batch)
        assertNull(ledger.findEntry(b)?.title)
        assertEquals(old.note,ledger.findEntry(b)?.note)
    }

    @Test fun cancelConflictAndManualOnly() = runBlocking {
        val a = add("水费")
        val b = add("电费")
        val row = run(start(all))
        writes.resolve(row.conversationId,cards(row).first().batchId!!,emptySet())
        run(row)
        assertNull(ledger.findEntry(a)?.title)
        val next = run(start(all))
        val drafts = cards(next)
        val later = drafts.last().targetId!!
        add("已手改","保留",later)
        assertTrue(runCatching { writes.resolve(next.conversationId,drafts.first().batchId!!,drafts.map { it.id }.toSet()) }.isFailure)
        assertEquals("保留",ledger.findEntry(later)?.title)
        assertNull(ledger.findEntry(if (later==a) b else a)?.title)
        assertNull(titleSuggestion("？"))
        assertNull(titleSuggestion(""))
    }

    @Test fun changedDuringModelRequest() = runBlocking {
        add("车票")
        val row = start("统计账目")
        run(row,Model { t,_,_ ->
            if (t.roundCount==0) Completion.Success("",listOf(ToolCall("q","query_ledger","""{"scope":"all"}""")),"tool_calls")
            else {
                add("水电")
                Completion.Success("支出 10.35 元",emptyList(),"stop")
            }
        })
        assertTrue(last(row),last(row).contains("变化"))
    }

    @Test fun e05And06BusinessProgressAndPauseReasons() = runBlocking {
        repeat(5) { add("样本$it") }
        for (mode in listOf("time","repeat","bad")) {
            val t=start("查询账目")
            var now=0L
            var n=0
            val model=Model { _,_,_ ->
                if (mode=="time") now=180000L
                val keyword="样本"+minOf(n++,4)
                val scope=if (mode=="bad") "invalid" else "all"
                Completion.Success("",listOf(ToolCall("call$n","query_ledger",
                    """{"scope":"$scope","keyword":"$keyword"}""")),"tool_calls")
            }
            val r=TurnLoop(repo,tools,model,clock=cn.jkp.qingji.domain.time.TimeProvider { now })
                .run(t.conversationId,t.id)
            assertEquals("waiting_user",r.status)
            val message=requireNotNull(r.lastError)
            assertTrue(message, message.contains(when(mode) {
                "time" -> "时间较长"
                "bad" -> "查询未成功"
                else -> "已读取 5 条不同记录"
            }))
            assertFalse(message.contains("步"))
            if (mode=="repeat") assertEquals(7,n)
            assertTrue(cards(t).isEmpty())
        }
    }

    @Test fun e07TopicOverrideAndE08ChangesOnly() = runBlocking {
        for (manual in listOf(false,true)) {
            val t=start("你好")
            repo.checkpoint(t,"terminal",emptyList())
            if (manual) repo.renameSession(t.conversationId,"你好")
            start("帮我整理账目标题",t.conversationId)
            assertEquals(if (manual) "你好" else "整理账目标题",repo.title(t.conversationId).first())
        }
        val old=JSONObject("""{"note":"缴费","type":"expense","refund":false,"amount":"10.00","timestamp":1797787335039,"category":"居住"}""")
        val payload=JSONObject().put("before",old).put("after",JSONObject(old.toString()).put("title","缴费"))
        val summary=cn.jkp.qingji.domain.interaction.proposalSummary(payload.toString(),"propose_edit","entry")
        assertTrue(summary, summary.contains("标题  未填写 → 缴费"))
        assertFalse(summary,summary.contains(".039") || summary.contains("退款"))
        assertEquals(1,Regex("缴费").findAll(describeRecord("entry",payload.getJSONObject("after"))).count())
    }

    @Test fun manualTitleOnlyStaleScopeAndSecondPage() = runBlocking {
        val ids=List(21) { add(if (it==0) "" else "生活用品") }
        val t=run(start("检查全部历史里没填标题的账目"))
        assertTrue(last(t).contains("21 笔缺标题"))
        val next=run(start("下一页",t.conversationId))
        val payload=JSONObject(repo.messages(t.conversationId).first().last().payload!!)
        val page=payload.getJSONObject("titleReview")
        assertEquals(ids.first(),page.getJSONArray("items").getJSONObject(0).getLong("id"))
        val pending=run(start("补一下标题",next.conversationId))
        val only=cards(pending).single()
        assertEquals(ids.first(),only.targetId)
        assertTrue(runCatching { writes.resolve(t.conversationId,only.batchId!!,setOf(only.id)) }.isFailure)
        writes.revise(only,mapOf("title" to "手工确认"))
        val saved=writes.resolve(t.conversationId,only.batchId!!,setOf(only.id))
        run(saved)
        assertEquals("手工确认",ledger.findEntry(ids.first())?.title)
        assertNull(ledger.findEntry(ids.first())?.note)
        assertTrue(last(t).contains("20 笔缺标题"))
        val query=page.getJSONObject("query").put("result_handle",page.getString("page"))
        val command=JSONObject().put("localReview",JSONObject().put("preview",true).put("query",query))
        val stale=run(repo.start("预览补齐账目标题","fixed","https://example.invalid",command.toString(),t.conversationId))
        assertTrue(last(stale),last(stale).contains("已变化"))
        assertTrue(cards(stale).isEmpty())
    }

    @Test fun e02RejectUnsupportedNumberAndWrongTool() = runBlocking {
        add("短途出行")
        val result=checkedAnswer("查询",claim,emptyList(),false,{_,_->""},ReadEvidence(tools, java.time.LocalDate.of(2025, 6, 15)))
        assertTrue(result?.getString("content")?.contains("尚未核实")==true)
        val row=start("查一下账目")
        run(row,Model { t,_,_ ->
            if (t.roundCount==0) Completion.Success("",listOf(ToolCall("q","query_ledger","""{"scope":"all"}""")),"tool_calls")
            else Completion.Success("收入999.99元，共100笔",emptyList(),"stop")
        })
        assertFalse(last(row),last(row).contains("999") || last(row).contains("100笔"))
        val invalid=start("请核实最近一季度账目的标题是否为空")
        run(invalid,Model { _,_,defs ->
            assertFalse(defs.toString().contains("propose_edit"))
            Completion.Success("",listOf(ToolCall("w","complete_task","""{"id":"1"}""")),"tool_calls")
        })
        assertTrue(cards(invalid).isEmpty())
        assertTrue(last(invalid).contains("未执行"))
    }

    @Test fun recheckFromOldReceiptReadsNewDataAndCannotWrite() = runBlocking {
        val id=add("房租")
        val a=run(start("检查所有账目的标题是否为空"))
        val query=JSONObject(repo.messages(a.conversationId).first().last().payload!!)
            .getJSONObject("titleReview").getJSONObject("query")
        add("房租","租金",id)
        val command=cn.jkp.qingji.domain.interaction.ReviewAction(query.toString(),
            cn.jkp.qingji.domain.interaction.ReviewAction.Mode.Check)
        val params=JSONObject().put("localReview",command.request()).toString()
        val b=run(repo.start("重新检查账目标题","fixed","https://example.invalid",params,a.conversationId))
        assertTrue(last(b).contains("均已填写"))
        assertTrue(cards(b).isEmpty())
    }

    @Test fun readOnlyScopeAndConflictNeedsNewDecision() = runBlocking {
        val id=add("停车费")
        val q=run(start("检查所有家用分类的账目是否缺标题"))
        assertTrue(last(q).contains("家用") && last(q).contains("1 笔缺标题"))
        assertTrue(cards(q).isEmpty())
        val wrong=run(start("检查全部历史里不存在的分类是否缺标题"))
        assertTrue(last(wrong).contains("无法确认筛选条件"))
        val offer=run(start(all))
        val draft=cards(offer).single()
        add("停车费","已填写",id)
        val failed=runCatching { writes.resolve(offer.conversationId,draft.batchId!!,setOf(draft.id)) }
        assertTrue(failed.isFailure)
        assertFalse(writes.waiting(offer.conversationId,offer.id))
        assertEquals("terminal",repo.turn(offer.conversationId,offer.id).status)
        val fresh=run(start(all,offer.conversationId))
        assertTrue(cards(fresh).isEmpty())
        assertEquals("已填写",ledger.findEntry(id)?.title)
    }

    @Test fun unrelatedWriteDuringReadAndSummaryFabrication() = runBlocking {
        val q=run(start("查一下车票的信息"),Model { _,_,_ ->
            Completion.Success("",listOf(ToolCall("x","propose_idea","""{"content":"不应新增"}""")),"tool_calls")
        })
        assertTrue(cards(q).isEmpty())
        assertTrue(last(q).contains("未执行"))
        val t=start("总结一下")
        val a=JSONObject().put("role","assistant").put("content",claim)
        repo.checkpoint(t,"terminal",listOf(a))
        val end=repo.lastSeq(t.conversationId)
        repo.summarize(t.conversationId,end,end,"当前目标：检查标题\n关键结论：$claim")
        val next=start("请再检查",t.conversationId)
        val text=ModelContextBuilder.build(repo.context(t.conversationId),next.id).toString()
        assertFalse(text.contains(claim))
    }

    @Test fun priorRangeAndMislabelledTotals() = runBlocking {
        add("车费")
        ledger.save(null,LedgerInput("expense",false,"15",category,"茶",1762000000039L,""))
        val a=run(start("核实2025年6月账目是否有空标题"))
        val b=run(start("你确定，每一条数据的标题都存在？",a.conversationId))
        assertTrue(last(b),last(b).contains("2025-06-01") && last(b).contains("1 笔缺标题"))
        val c=run(start("再检查全部历史账目的标题是否为空",b.conversationId))
        assertTrue(last(c),last(c).contains("2 笔缺标题"))
        val d=run(start("查账目"),Model { t,_,_ ->
            if (t.roundCount==0) Completion.Success("",listOf(ToolCall("q","query_ledger","""{"scope":"all"}""")),"tool_calls")
            else Completion.Success("收入25.35元，支出0.00元",emptyList(),"stop")
        })
        assertTrue(last(d), last(d).contains("支出 25.35 元") && last(d).contains("收入 0.00 元"))
    }
}
