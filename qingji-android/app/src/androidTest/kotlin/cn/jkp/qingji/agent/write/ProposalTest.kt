package cn.jkp.qingji.agent.write

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.*
import cn.jkp.qingji.agent.tools.*
import cn.jkp.qingji.agent.transport.*
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.conversation.*
import cn.jkp.qingji.data.conversation.session.*
import cn.jkp.qingji.data.settings.*
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.data.task.*
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.chat.ProposalCard
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*

class ProposalTest {
    @get:Rule val compose = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx,QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val writes = ProposalRepository(db)
    private val ledger = LedgerRepository(db)
    private val tasks = TaskRepository(db)
    private val tools = ToolRegistry(writeTools())
    private val book = ToolCall("1","propose_entry","""{"type":"expense","amount":"35","category":"餐饮"}""")
    private val task = ToolCall("2","propose_task","""{"title":"复核账单"}""")
    private fun loop(vararg calls: ToolCall) = TurnLoop(repo,tools,Model { t,_,_ ->
        if (t.roundCount == 0) Completion.Success("",calls.toList(),"tool_calls")
        else Completion.Success("ok",emptyList(),"stop")
    },writes)
    private suspend fun begin(vararg calls: ToolCall): List<SessionProposal> {
        val turn = repo.start("测试","test","https://example.invalid","{}")
        assertEquals("waiting_user",loop(*calls).run(turn.conversationId, turn.id).status)
        return writes.cards(turn.conversationId, turn.id).first()
    }
    @After fun close() { db.close() }

    private suspend fun resumeWithReceipts(turn: SessionTurn): Map<String, JSONObject> {
        val receipts = mutableMapOf<String, JSONObject>()
        val model = Model { _, history, _ ->
            repeat(history.length()) { index ->
                val item = history.getJSONObject(index)
                if (item.getString("role") == "tool") {
                    receipts[item.getString("tool_call_id")] = JSONObject(item.getString("content"))
                }
            }
            Completion.Success("ok", emptyList(), "stop")
        }
        assertEquals("terminal", TurnLoop(repo, tools, model, writes).run(turn.conversationId, turn.id).status)
        return receipts
    }

    @Test fun entryTitleAndNoteSurviveConfirmationAndAmountEdit() = runBlocking {
        ledger.addCategory("餐饮")
        val row = begin(book).single()
        writes.revise(row, mapOf("title" to "晚饭", "note" to "海底捞，和朋友一起"))
        val turn = writes.resolve(row.conversationId, row.batchId!!, setOf(row.id))
        val result = resumeWithReceipts(turn).getValue(book.id)
        val id = result.getLong("id")
        assertEquals("晚饭", result.getJSONObject("saved_entry").getString("title"))
        val edit = begin(ToolCall("price", "propose_edit",
            """{"kind":"entry","id":$id,"amount":"128"}""")).single()
        writes.resolve(edit.conversationId, edit.batchId!!, setOf(edit.id))
        val saved = requireNotNull(ledger.findEntry(id))
        assertEquals("晚饭", saved.title)
        assertEquals("海底捞，和朋友一起", saved.note)
        assertEquals(12800L, saved.amountFen)
    }

    @Test fun editedTaskReceiptUsesCommittedSchedule() = runBlocking {
        val row = begin(task).single()
        writes.revise(row, mapOf("title" to "  校园卡充值  ", "note" to "仅本地备注",
            "startDate" to "2026-12-21", "startTime" to "09:30", "dueDate" to "2026-12-23", "dueTime" to "11:45"))
        val turn = writes.resolve(row.conversationId, row.batchId!!, setOf(row.id))
        val saved = tasks.observeTasks().first().single()
        assertEquals("09:30", saved.startTime)
        // 有提醒时本地生成回执，无需再把排期交给模型。直接核对原协议的工具结果。
        assertTrue(saved.startReminder && saved.dueReminder)
        val model = Model { _,_,_ -> error("有提醒的简单写入必须使用本地结果") }
        assertEquals("terminal", TurnLoop(repo,tools,model,writes).run(turn.conversationId, turn.id).status)
        val resultRow = repo.context(turn.conversationId).single { it.role=="tool" && it.toolCallId==task.id }
        val result = JSONObject(JSONObject(resultRow.payload!!).getString("content"))
        assertEquals("done", result.getString("status"))
        assertEquals(saved.id, result.getLong("id"))
        val fact = result.getJSONObject("saved_task")
        assertEquals("校园卡充值", fact.getString("title"))
        assertEquals(saved.startDate, fact.getString("startDate"))
        assertEquals(saved.startTime, fact.getString("startTime"))
        assertEquals(saved.dueDate, fact.getString("dueDate"))
        assertEquals(saved.dueTime, fact.getString("dueTime"))
        assertFalse(fact.has("note"))
        assertFalse(fact.has("version"))
    }

    @Test fun editedTaskReceiptClearsOldTimesAndOmitsSkippedRows() = runBlocking {
        val id = tasks.create("原待办", "")
        val edit = ToolCall("e", "propose_edit",
            """{"kind":"task","id":$id,"startDate":"2026-12-21","startTime":"09:30","dueDate":"2026-12-23","dueTime":"11:45"}""")
        val rows = begin(task, edit)
        val row = rows.single { it.tool == "propose_edit" }
        writes.revise(row, mapOf("startDate" to "", "startTime" to "", "dueTime" to ""))
        val receipts = resumeWithReceipts(writes.resolve(row.conversationId, row.batchId!!, setOf(row.id)))
        val skipped = receipts.getValue(task.id)
        assertEquals("cancelled", skipped.getString("status"))
        assertFalse(skipped.has("saved_task"))
        val fact = receipts.getValue(edit.id).getJSONObject("saved_task")
        assertEquals("", fact.getString("startDate"))
        assertEquals("", fact.getString("startTime"))
        assertEquals("2026-12-23", fact.getString("dueDate"))
        assertEquals("", fact.getString("dueTime"))
    }

    @Test fun selectiveConfirmation() = runBlocking {
        ledger.addCategory("餐饮")
        val rows = begin(book,task)
        var chosen = emptySet<Long>()
        compose.setContent { ProposalCard(rows,false) { chosen=it } }
        compose.onAllNodes(isToggleable())[1].performClick()
        compose.onNodeWithText("确认所选（1）").performClick()
        assertEquals(setOf(rows.first().id),chosen)
        val batch = rows.first().batchId!!
        coroutineScope { repeat(2) { launch { writes.resolve(rows.first().conversationId, batch,chosen) } } }
        ProposalRepository(db).resolve(rows.first().conversationId, batch,chosen)
        assertEquals(3500L,ledger.observeTotals(0,Long.MAX_VALUE).first().expense)
        assertTrue(tasks.observeTasks().first().isEmpty())
        assertEquals("terminal",loop().run(rows.first().conversationId, rows.first().turnId!!).status)
    }

    @Test fun cancelAndEdit() = runBlocking {
        val rows = begin(task)
        writes.resolve(rows.first().conversationId, rows.first().batchId!!,emptySet())
        assertTrue(tasks.observeTasks().first().isEmpty())
        val id = tasks.create("旧","")
        val edit = begin(ToolCall("x","propose_edit","""{"kind":"task","id":$id,"title":"新"}""")).single()
        writes.resolve(edit.conversationId, edit.batchId!!,setOf(edit.id))
        assertEquals("新",tasks.findActive(id)!!.title)
        val delete = begin(ToolCall("d","propose_delete","""{"kind":"task","id":$id}""")).single()
        writes.resolve(delete.conversationId, delete.batchId!!,setOf(delete.id))
        assertNull(tasks.findActive(id))
    }

    @Test fun undoAndPolicy() = runBlocking {
        var now = 1000L
        val auto = ProposalRepository(db,TimeProvider { now }) { false }
        val explicit = task.copy(arguments="""{"title":"自动","explicit":true}""")
        val strict = begin(explicit).single()
        writes.resolve(strict.conversationId, strict.batchId!!,emptySet())
        suspend fun execute(call: ToolCall): SessionTurn {
            val input = when (call.name) {
                "propose_task" -> "添加待办自动"
                "complete_task" -> "标记自动已完成"
                else -> "删除待办自动"
            }
            val turn = repo.start(input,"test","https://example.invalid","{}")
            return TurnLoop(repo,tools,Model { t,_,_ ->
                if (t.roundCount == 0) Completion.Success("",listOf(call),"tool_calls")
                else Completion.Success("ok",emptyList(),"stop")
            },auto).run(turn.conversationId, turn.id)
        }
        val turn = execute(explicit)
        val item = tasks.observeTasks().first().single()
        val batch = auto.committed(turn.conversationId).first().single().batchId!!
        val source = withContext(Dispatchers.IO) {
            db.openHelper.readableDatabase.query("SELECT source FROM activity_event ORDER BY id DESC LIMIT 1").use {
                it.moveToFirst(); it.getString(0)
            }
        }
        assertEquals("ai",source)
        now += 5000
        assertTrue(runCatching { auto.undo(turn.conversationId, batch) }.isFailure)
        val complete = execute(ToolCall("x","complete_task","""{"id":${item.id}}"""))
        assertNotNull(tasks.findActive(item.id)?.completedTime)
        auto.undo(complete.conversationId, auto.committed(complete.conversationId).first().single().batchId!!)
        assertNull(tasks.findActive(item.id)?.completedTime)
        val deletion = execute(ToolCall("x","propose_delete","""{"kind":"task","id":${item.id},"explicit":true}"""))
        assertEquals("waiting_user",deletion.status)
        assertNotNull(tasks.findActive(item.id))
    }

    @Test fun undoGroup() = runBlocking {
        ledger.addCategory("餐饮")
        val rows = begin(book,task)
        val batch = rows.first().batchId!!
        writes.resolve(rows.first().conversationId, batch,rows.map { it.id }.toSet())
        writes.undo(rows.first().conversationId, batch)
        assertTrue(tasks.observeTasks().first().isEmpty())
        assertEquals(0L,ledger.observeTotals(0,Long.MAX_VALUE).first().count)
        assertTrue(runCatching { writes.undo(rows.first().conversationId, batch) }.isFailure)
    }

    @Test fun reviseBeforeCommit() = runBlocking {
        val row = begin(task).single()
        var change: Map<String,String>? = null
        compose.setContent { ProposalCard(listOf(row),false,edit={ _,values -> change=values }) {} }
        compose.onNodeWithText("编辑").performClick()
        compose.onNodeWithText("标题").performTextReplacement("核对明细")
        compose.onNodeWithText("保存修改").performClick()
        val interaction = InteractionRepository(db)
        val before = interaction.byBatch(row.conversationId, row.batchId!!).single()
        writes.revise(row,checkNotNull(change))
        val revised = interaction.byBatch(row.conversationId, row.batchId).single()
        assertEquals(before.revision + 1, revised.revision)
        assertTrue(revised.definition.contains("核对明细"))
        assertFalse(revised.definition.contains("复核账单"))
        assertTrue(tasks.observeTasks().first().isEmpty())
        writes.resolve(row.conversationId, row.batchId,setOf(row.id))
        assertEquals("核对明细",tasks.observeTasks().first().single().title)
    }

    @Test fun labelCardShowsActionAndImpact() {
        runBlocking {
        val food = ledger.addCategory("餐饮")
        ledger.save(null, LedgerInput("expense", false, "12", food, "午饭", 10L))
        val row = begin(ToolCall("l", "propose_label",
            """{"kind":"category","action":"rename","name":"餐饮","newName":"餐饮美食"}""")).single()
        compose.setContent { ProposalCard(listOf(row), false) {} }
        compose.onNodeWithText("确认修改").assertExists()
        compose.onNodeWithText("餐饮 → 餐饮美食").assertExists()
        compose.onNodeWithText("历史 1 笔账目同步显示新名称").assertExists()
        }
    }

    @Test fun liveBook() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveBook") == "true")
        val category = ledger.addCategory("餐饮")
        val settings = LlmRepository(QingjiDatabase.getInstance(ctx),LlmKeyStore(ctx))
        val selection = checkNotNull(settings.observeCurrent().first())
        val turn = repo.start("请调用 propose_entry 记一笔餐饮支出，午饭35元，类别餐饮。",selection.model.modelKey,
            selection.provider.baseUrl,org.json.JSONObject().put("provider",selection.provider.providerKey).toString())
        val loop = TurnLoop(repo,tools,LiveModel(settings),writes)
        assertEquals("waiting_user",loop.run(turn.conversationId, turn.id).status)
        val row = writes.cards(turn.conversationId, turn.id).first().single()
        assertEquals(0L,ledger.observeTotals(0,Long.MAX_VALUE).first().count)
        writes.resolve(row.conversationId, row.batchId!!,setOf(row.id))
        assertEquals("terminal",loop.run(turn.conversationId, turn.id).status)
        assertEquals(3500L,ledger.observeTotals(0,Long.MAX_VALUE,category).first().expense)
    }
}
