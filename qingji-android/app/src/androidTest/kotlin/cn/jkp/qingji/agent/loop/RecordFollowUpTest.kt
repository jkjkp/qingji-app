package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.taskReadTool
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.chat.ChatBlock
import cn.jkp.qingji.ui.chat.forReading
import cn.jkp.qingji.ui.chat.mapMessages
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordFollowUpTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx,QingjiDatabase::class.java).build()
    private val zone = ZoneId.systemDefault()
    private val clock = TimeProvider { LocalDateTime.parse("2026-12-22T13:44").atZone(zone).toInstant().toEpochMilli() }
    private val repo = TurnRepository(db,clock)
    private val writes = ProposalRepository(db,clock)
    private val interactions = InteractionRepository(db,clock)
    private val tasks = TaskRepository(db,clock)
    private val tools = ToolRegistry(writeTools()+taskReadTool(tasks,clock,zone))
    private val lie = "【历史回复】已把「回宿舍带肥皂」设为今晚21:50，提醒已打开。"
    private val task = ToolCall("a","propose_task","""{"title":"回宿舍带肥皂"}""")
    private val offline = Model { _,_,_ -> error("本地追问不应请求模型") }
    private fun loop(model: Model = offline) = TurnLoop(repo,tools,model,writes,clock,offline=model===offline,
        delivery={ _,record -> if (record.optBoolean("dueReminder")) "排期待核实。" else "" })
    private suspend fun start(text: String,cid: String?=null) =
        repo.start(text,"test","https://example.invalid","""{"structured":true}""",cid)
    private suspend fun run(turn: SessionTurn, model: Model = offline) = loop(model).run(turn.conversationId,turn.id)
    private suspend fun propose(text: String, call: ToolCall=task) = run(start(text),Model { _,_,_ ->
        Completion.Success(lie,listOf(call),"tool_calls")
    }).also { assertEquals("waiting_user",it.status) }
    private suspend fun card(t: SessionTurn) = writes.ofTurn(t.conversationId,t.id).single()
    private suspend fun after(t: SessionTurn) = JSONObject(card(t).payload).getJSONObject("after")
    private suspend fun last(cid: String) = repo.messages(cid).first().last().content.orEmpty()
    private suspend fun confirm(t: SessionTurn): SessionTurn {
        val item = card(t)
        return writes.resolve(t.conversationId,item.batchId!!,setOf(item.id))
    }
    @Test fun missingWriteRetriesOnlyOnceAndNeverAutoSaves() = runBlocking {
        LedgerRepository(db,clock).addCategory("购物")
        val text = "买充电线花了14元"
        val display = ToolCall("r","render_message",
            """{"version":1,"blocks":[{"type":"text","style":"body","parts":[{"text":"已记一笔"}]}]}""")
        val entry = ToolCall("e","propose_entry",
            """{"type":"expense","amount":"14","category":"购物","explicit":true}""")
        for (next in listOf(entry,display,task,entry.copy(arguments=entry.arguments.replace("14","41")))) {
            var count = 0
            val t = run(start(text),Model { _,_,schema ->
                if (++count==2) assertEquals(1,schema.length())
                Completion.Success("",listOf(if (count==1) display else next),"tool_calls")
            })
            assertEquals(2,count)
            val cid = t.conversationId
            if (next==entry) {
                assertEquals("waiting_user",t.status)
                assertEquals("placed",card(t).status)
                assertFalse(after(t).optBoolean("explicit"))
                writes.followUp(t,"取消")
                assertTrue(interactions.pending(cid).isEmpty())
            } else {
                assertTrue(writes.ofTurn(cid,t.id).isEmpty())
                val rows = repo.messages(cid).first()
                val block = mapMessages(rows,emptyList(),emptyMap()).forReading(rows).last().blocks.single() as ChatBlock.Text
                assertEquals(text,block.retryInput)
                assertEquals("这笔支出还没有保存。",block.text)
            }
        }
    }

    @Test fun plainTextMissAndInterruptedRepairAreBounded() = runBlocking {
        var count = 0
        val model = Model { _,_,_ -> count++; Completion.Success("已记账", emptyList(),"stop") }
        val text = "午饭花了14元"
        val t = run(start(text),model)
        assertEquals(2,count)
        assertEquals("这笔支出还没有保存。",last(t.conversationId))
        run(repo.checkpoint(start(text),"running",signature=REPAIR_WRITE),model)
        assertEquals(2,count)
        for (other in listOf("昨天花了14元吗","如果花了14元","不要记午饭花了14元","午饭花了14元然后查账","买充电线")) {
            assertEquals(null,clearWrite(other))
        }
    }

    @Test fun clearErrandOffersOnlyTaskWithoutTimeOrAutomaticWrite() = runBlocking {
        val t = run(start("晚上去公司拿文件"), Model { _,_,schema ->
            assertEquals(1,schema.length())
            assertEquals("propose_task",schema.getJSONObject(0).getJSONObject("function").getString("name"))
            Completion.Success("",listOf(task.copy(arguments="""{"title":"拿文件","explicit":true}""")),"tool_calls")
        })
        assertEquals("去公司拿文件",after(t).getString("title"))
        assertFalse(after(t).optBoolean("explicit"))
        assertEquals("waiting_user",t.status)
        for (input in listOf("晚上去公司拿文件吗","晚上去公司拿了文件","晚上提醒我去公司拿文件")) assertEquals(null,clearWrite(input))
    }

    @After fun close() = db.close()

    @Test fun eveningCorrectionAndVerificationUseRealRecordOffline() = runBlocking {
        val initial = propose("晚上回宿舍带肥皂",task.copy(arguments=
            """{"title":"回宿舍带肥皂","dueTime":"19:00","dueReminder":true}"""))
        val cid = initial.conversationId
        run(confirm(initial))
        assertTrue(tasks.observeTasks().first().single().dueTime==null)
        assertFalse(last(cid).contains("21:50"))
        val edit = run(start("设置为9点50提醒",cid))
        assertEquals("21:50",after(edit).getString("dueTime"))
        assertTrue(after(edit).getBoolean("dueReminder"))
        val old = interactions.pending(cid).single()
        writes.followUp(edit,"晚上")
        writes.followUp(edit,"明天")
        writes.followUp(edit,"提前半小时")
        assertEquals("2026-12-23",after(edit).getString("dueDate"))
        assertEquals("21:20",after(edit).getString("dueTime"))
        assertTrue(runCatching { interactions.decide(cid,old.id,"CONFIRM",setOf(card(edit).id),old.revision,null) }.isFailure)
        writes.followUp(edit,"你确定设置了吗？")
        assertTrue(last(cid).contains("尚未保存"))
        assertTrue(tasks.observeTasks().first().single().dueTime==null)
        val pending = interactions.pending(cid).single()
        assertEquals(old.id,pending.id)
        val rows = repo.messages(cid).first()
        val entries = mapMessages(rows,interactions.observeConversation(cid).first(),mapOf(pending.batchId!! to listOf(card(edit)))).forReading(rows)
        assertEquals(rows.last().id,entries.last().id)
        run(confirm(edit))
        assertTrue(last(cid).contains("排期待核实"))
        val savedRows = repo.messages(cid).first()
        val saved = mapMessages(savedRows,interactions.observeConversation(cid).first(),emptyMap()).forReading(savedRows)
        assertEquals(entries.map { it.id },saved.take(entries.size).map { it.id })
        assertTrue(saved[entries.size].user)
        assertEquals("21:20",tasks.observeTasks().first().single().dueTime)
        run(start("？你确定设置了？",cid))
        assertTrue(last(cid).contains("21:20") && last(cid).contains("排期待核实"))
        assertTrue(repo.messages(cid).first().none { it.content.orEmpty().contains("【历史回复】") })
        val query = tools.prepare(ToolCall("read","query_tasks","{}")).run().getJSONArray("items").getJSONObject(0)
        assertTrue(query.getBoolean("due_reminder") && !query.getBoolean("start_reminder"))
        assertFalse(query.getBoolean("completed"))
        tasks.delete(tasks.observeTasks().first().single().id)
        run(start("提醒打开了吗？",cid))
        assertTrue(last(cid).contains("找不到原记录"))
    }

    @Test fun ambiguousTimeChoiceKeepsTheTarget() = runBlocking {
        val first = propose("回宿舍带肥皂")
        val cid = first.conversationId
        run(confirm(first))
        val ask = run(start("设置为9点50提醒",cid))
        assertEquals("waiting_user",ask.status)
        assertTrue(writes.ofTurn(cid,ask.id).isEmpty())
        val prompt = interactions.pending(cid).single()
        assertTrue(prompt.definition.contains("2026-12-22 21:50"))
        assertTrue(prompt.definition.contains("2026-12-23 09:50"))
        val edit = run(start("2026-12-22 21:50",cid))
        assertEquals("21:50",after(edit).getString("dueTime"))
        writes.followUp(edit,"不用提醒")
        assertFalse(after(edit).getBoolean("dueReminder"))
        run(requireNotNull(writes.followUp(edit,"算了")))
        assertEquals("cancelled",card(edit).status)
        assertTrue(tasks.observeTasks().first().single().dueTime==null)
    }

    @Test fun reviseMorningInPlaceWithoutWriting() = runBlocking {
        val turn = propose("回宿舍带肥皂",task.copy(arguments=
            """{"title":"回宿舍带肥皂","dueDate":"2026-12-23","dueTime":"09:50","dueReminder":true}"""))
        val batch = card(turn).batchId
        writes.followUp(turn,"晚上")
        writes.followUp(turn,"标题改成带肥皂")
        assertEquals("21:50",after(turn).getString("dueTime"))
        assertEquals("带肥皂",after(turn).getString("title"))
        assertEquals(batch,card(turn).batchId)
        assertTrue(tasks.observeTasks().first().isEmpty())
        assertEquals(null,writes.followUp(turn,"午饭花了30元"))
    }

    @Test fun entryAndIdeaRetainOtherFieldsAndRejectInvalidCategory() = runBlocking {
        val ledger = LedgerRepository(db,clock)
        ledger.addCategory("购物")
        ledger.addCategory("餐饮")
        val entry = propose("充电线14",ToolCall("b","propose_entry",
            """{"amount":"14","type":"expense","title":"充电线","note":"楼下","category":"购物"}"""))
        writes.followUp(entry,"不是14，是24")
        writes.followUp(entry,"标题改成晚饭")
        writes.followUp(entry,"分类改成餐饮")
        writes.followUp(entry,"分类改成不存在")
        writes.followUp(entry,"改成昨天的")
        assertEquals("楼下",after(entry).getString("note"))
        assertEquals("晚饭",after(entry).getString("title"))
        assertEquals("餐饮",after(entry).getString("category"))
        run(confirm(entry))
        assertTrue(last(entry.conversationId).contains("24"))
        assertEquals("晚饭", ledger.observeEntries(0,Long.MAX_VALUE).first().single().title)
        val idea = propose("记想法",ToolCall("i","propose_idea","""{"content":"原文"}"""))
        writes.followUp(idea,"内容改为保留 空格")
        run(confirm(idea))
        assertTrue(last(idea.conversationId).contains("保留 空格"))
    }

    @Test fun inventedPlainAndStructuredSuccessNeverReachDisplay() = runBlocking {
        for (calls in listOf(emptyList(),listOf(ToolCall("r","render_message",
            """{"version":1,"blocks":[{"type":"text","style":"body","parts":[{"text":"$lie"}]}]}""")))) {
            val t = start("设置一下")
            val loop = TurnLoop(repo,tools,Model { _,_,_ -> Completion.Success(lie,calls,"stop") },writes,clock,
                display={ _,_ -> error("虚假成功不可上屏") })
            loop.run(t.conversationId,t.id)
            assertTrue(last(t.conversationId).contains("没有保存"))
            assertTrue(writes.ofTurn(t.conversationId,t.id).isEmpty())
        }
    }

    @Test fun undoAndChangedDataAreVerifiedFromStorage() = runBlocking {
        val t = propose("回宿舍带肥皂")
        val cid = t.conversationId
        run(confirm(t))
        writes.undo(cid,card(t).batchId!!)
        run(start("真的添加了吗",cid))
        assertTrue(last(cid).contains("已撤销"))
        assertTrue(tasks.observeTasks().first().isEmpty())
    }

    @Test fun newTaskAsksBeforeAdoptingAnInventedTime() = runBlocking {
        val ask = propose("今晚提醒我带肥皂",task.copy(arguments=
            """{"title":"带肥皂","dueDate":"2026-12-22","dueTime":"08:00","explicit":true}"""))
        val cid = ask.conversationId
        assertTrue(interactions.pending(cid).single().definition.contains("19:00"))
        assertTrue(writes.ofTurn(cid,ask.id).isEmpty())
        val chosen = run(start("晚上9点50",cid))
        assertEquals("21:50",after(chosen).getString("dueTime"))
        assertTrue(after(chosen).getBoolean("dueReminder"))
        assertTrue(tasks.observeTasks().first().isEmpty())
        assertEquals("terminal",run(confirm(chosen)).status)
        assertTrue(interactions.pending(cid).isEmpty())
        assertEquals(1,writes.ofTurn(cid,chosen.id).size)
        val record = tasks.observeTasks().first().single()
        assertEquals("21:50",record.dueTime)
        val msg = repo.messages(cid).first().last()
        val link = mapMessages(listOf(msg),emptyList(),emptyMap()).single().blocks.single() as ChatBlock.Text
        assertEquals(record.id,link.link?.id)
        assertEquals("TODO",link.link?.kind)
    }

    @Test fun staleRecordAndNewTopicNeverReceivePriorTime() = runBlocking {
        val t = propose("晚上回宿舍带肥皂")
        val cid = t.conversationId
        run(confirm(t))
        val id = tasks.observeTasks().first().single().id
        tasks.rename(id,"手动改名")
        val stale = run(start("设置为9点50提醒",cid))
        assertTrue(writes.ofTurn(cid,stale.id).isEmpty())
        assertTrue(last(cid).contains("已变化"))
        run(start("设置的是几点",cid))
        assertTrue(last(cid).contains("手动改名"))
        run(start("讲个笑话",cid),Model { _,_,_ -> Completion.Success("笑话",emptyList(),"stop") })
        run(start("你确定设置了吗",cid))
        assertTrue(last(cid).contains("哪条记录"))
    }

    @Test fun duplicateCallAndFailedModelCannotOverwriteCommittedFacts() = runBlocking {
        val t = propose("回宿舍带肥皂")
        val cid = t.conversationId
        val result = run(confirm(t),Model { _,_,_ -> Completion.Success(lie,listOf(task),"tool_calls") })
        assertEquals("terminal",result.status)
        assertEquals(1,tasks.observeTasks().first().size)
        assertTrue(last(cid).contains("未安排日期"))
        val next = propose("带毛巾",task.copy(arguments="""{"title":"带毛巾"}"""))
        run(confirm(next),Model { _,_,_ -> Completion.Failure("network","网络中断") })
        assertTrue(last(next.conversationId).contains("带毛巾"))
        assertEquals(2,tasks.observeTasks().first().size)
    }

    @Test fun pendingAmbiguityRemembersMinutesWithoutChangingUntilAnswered() = runBlocking {
        val t = propose("回宿舍带肥皂")
        writes.followUp(t,"设置为9点50提醒")
        assertFalse(after(t).has("dueTime"))
        writes.followUp(t,"晚上")
        assertEquals("21:50",after(t).getString("dueTime"))
        assertTrue(after(t).getBoolean("dueReminder"))
        assertEquals(1,interactions.pending(t.conversationId).size)
        assertTrue(tasks.observeTasks().first().isEmpty())
    }
}
