package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.tools.*
import cn.jkp.qingji.agent.transport.*
import cn.jkp.qingji.data.conversation.*
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.*
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.settings.*
import cn.jkp.qingji.data.search.SearchRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import java.util.UUID

class TurnLoopTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val phase = InstrumentationRegistry.getArguments().getString("turnPhase")
    private val name = "turn-test-" + (InstrumentationRegistry.getArguments().getString("turnDb")?.let(UUID::fromString) ?: UUID.randomUUID())
    private val root = java.io.File(context.cacheDir, name)
    private fun open() = Room.databaseBuilder(context,QingjiDatabase::class.java,name).build().also { it.sessionDirectory = root }
    private var db = open()
    private val repo get() = TurnRepository(db)
    private val tools get() = ToolRegistry(readTools(TaskRepository(db),LedgerRepository(db),SearchRepository(db)))
    private suspend fun start() = repo.start("查询","fake","https://example.invalid","{}")
    private val one = ToolCall("a","query_tasks","{}")
    private val two = ToolCall("b","search","""{"keyword":"测试"}""")
    private fun calls(vararg calls: ToolCall) = Completion.Success("",calls.toList(),"tool_calls")
    private val done = Completion.Success("ok",emptyList(),"stop")
    @After fun close() { db.close(); if (phase != "write") { context.deleteDatabase(name); root.deleteRecursively() } }

    @Test fun processRestart() = runBlocking {
        Assume.assumeTrue(phase in listOf("write","read"))
        if (phase == "write") {
            val row = start()
            val result = TurnLoop(repo,tools,Model { _,_,_ -> calls(one) }).run(row.conversationId, row.id)
            assertEquals("waiting_user",result.status)
        } else {
            val row = repo.pending().single()
            val result = TurnLoop(repo,tools,Model { _,history,_ ->
                assertEquals("tool",history.getJSONObject(6).getString("role"))
                done
            }).run(row.conversationId, row.id)
            assertEquals("terminal",result.status)
            assertEquals(8L,result.checkpointSeq)
        }
    }

    @Test fun budgetAndLimit() = runBlocking {
        val row = start()
        var now = 0L
        val paused = TurnLoop(repo,tools,Model { _,_,_ -> now = 180000; calls(one) }, clock = TimeProvider { now }).run(row.conversationId, row.id)
        assertEquals("waiting_user",paused.status)
        val next = start()
        val limit = TurnLoop(repo,tools,Model { turn,_,_ ->
            TaskRepository(db).create("limit${turn.roundCount}","")
            calls(ToolCall("a","query_tasks", """{"keyword":"limit${turn.roundCount}"}"""))
        }).run(next.conversationId, next.id)
        assertEquals(32,limit.roundCount)
        assertEquals("terminal",limit.status)
    }

    @Test fun ordered() = runBlocking {
        val t = start()
        val result = TurnLoop(repo,tools,Model { turn,_,_ ->
            when(turn.roundCount) { 0 -> calls(one); 1 -> calls(two,one); else -> done }
        }).run(t.conversationId, t.id)
        assertEquals("terminal",result.status)
        val rows = repo.messages(t.conversationId).first()
        assertEquals((1L..7L).toList(),rows.map { it.seq })
        assertEquals(listOf("a","b","a"),rows.mapNotNull { it.toolCallId })
    }

    @Test fun stalledAndReopened() = runBlocking {
        val t = start()
        val paused = TurnLoop(repo,tools,Model { _,_,_ -> calls(one) }).run(t.conversationId, t.id)
        assertEquals("waiting_user",paused.status)
        assertEquals(3,paused.roundCount)
        db.close()
        db = open()
        assertEquals(t.id,repo.pending().single().id)
        val result = TurnLoop(repo,tools,Model { _,history,_ ->
            assertEquals(7,history.length())
            done
        }).run(t.conversationId, t.id)
        assertEquals("terminal",result.status)
    }

    @Test fun cutoffAndAbort() = runBlocking {
        val t = start()
        val cut = TurnLoop(repo,tools,Model { _,_,_ -> calls(one).copy(finishReason="length") }).run(t.conversationId, t.id)
        assertEquals("length",cut.lastError)
        assertEquals(1,repo.messages(t.conversationId).first().size)
        val next = start()
        val ready = CompletableDeferred<Unit>()
        val job = launch { TurnLoop(repo,tools,Model { _,_,_ -> ready.complete(Unit); awaitCancellation() }).run(next.conversationId, next.id) }
        ready.await()
        job.cancelAndJoin()
        assertTrue(repo.turn(next.conversationId, next.id).abortRequested)
    }

    @Test fun resumeActionSurvivesCompactionAndReopen() = runBlocking {
        val old = repo.start("旧消息".repeat(600), "test", "test", "{}")
        val cid = old.conversationId
        repo.checkpoint(old, "terminal")
        val current = repo.start("查账", "test", "test", """{"max":2048}""", cid)
        val paused = repo.checkpoint(current, "waiting_user", error = "等待继续")
        val resumed = requireNotNull(repo.decidePause(paused, true))
        val active = ContextBudget(repo, resumed, org.json.JSONArray()).rows()
        assertEquals("summary", active.first().kind)
        assertFalse(active.any { it.content == "继续本轮" })
        db.close()
        db = open()
        val messages = repo.messages(cid).first()
        assertEquals("继续本轮", messages.single { it.kind == "action_response" }.content)
        assertNull(repo.decidePause(paused, true))
    }

    @Test fun compactAndRecover() = runBlocking {
        val first = repo.start("请记住代号为青松","test","test","{}")
        repo.checkpoint(first,"terminal",listOf(org.json.JSONObject().put("role","assistant").put("content","代号青松")))
        repeat(50) {
            val old = repo.start("长会话第$it 段"+"样本".repeat(500),"test","test","{}",first.conversationId)
            repo.checkpoint(old,"terminal")
        }
        val t = repo.start("代号是什么","test","test","{}",first.conversationId)
        val budget = ContextBudget(repo,t,tools.definitions())
        val active = budget.rows()
        assertTrue(active.first().content!!.contains("青松"))
        assertTrue(active.first().content!!.length <= 400)
        assertEquals(54,repo.messages(t.conversationId).first().size)
        db.close()
        db = open()
        assertEquals(active,ContextBudget(repo,t,tools.definitions()).rows())
    }

    @Test fun liveLongConversation() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveLong") == "true")
        val settings = LlmRepository(QingjiDatabase.getInstance(context),LlmKeyStore(context))
        val s = checkNotNull(settings.observeCurrent().first())
        val params = org.json.JSONObject().put("provider",s.provider.providerKey).put("max",8192).toString()
        suspend fun add(text: String,cid: String?) = repo.start(text,s.model.modelKey,s.provider.baseUrl,params,cid)
        val first = add("记住本次测试代号为青松。",null)
        repo.checkpoint(first,"terminal",listOf(org.json.JSONObject().put("role","assistant").put("content","已记住青松")))
        repeat(10) {
            val row = add("背景资料$it ："+"山水田园".repeat(150),first.conversationId)
            repo.checkpoint(row,"terminal",listOf(org.json.JSONObject().put("role","assistant").put("content","已读")))
        }
        val t = add("本次测试代号是什么？只回答两个字。",first.conversationId)
        val end = TurnLoop(repo,tools,LiveModel(settings)).run(t.conversationId, t.id)
        assertNull(end.lastError)
        assertTrue(repo.summaryCount(t.conversationId).first()>0)
        assertTrue(repo.messages(t.conversationId).first().last().content.orEmpty().contains("青松"))
    }

    @Test fun liveQuery() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveQuery") == "true")
        val settings = LlmRepository(QingjiDatabase.getInstance(context),LlmKeyStore(context))
        val selection = checkNotNull(settings.observeCurrent().first())
        TaskRepository(db).create("蓝色测试便签","")
        val t = repo.start("请调用 query_tasks 查询标题含蓝色的待办，返回查到的完整标题。",selection.model.modelKey,
            selection.provider.baseUrl,org.json.JSONObject().put("provider",selection.provider.providerKey).toString())
        val result = TurnLoop(repo,tools,LiveModel(settings)).run(t.conversationId, t.id)
        assertNull(result.lastError)
        val rows = repo.messages(t.conversationId).first()
        assertTrue(rows.any { it.role=="tool" && it.payload.orEmpty().contains("蓝色测试便签") })
        assertTrue(rows.last().content.orEmpty().contains("蓝色测试便签"))
    }

    @Test fun reminderRejectsReplayedReadsButKeepsToolOrderAndTask() = runBlocking {
        val ledger = LedgerRepository(db)
        val tasks = TaskRepository(db)
        val all = ToolRegistry(readTools(tasks,ledger,SearchRepository(db)) + writeTools())
        val proposals = ProposalRepository(db)
        val first = repo.start("spend this month","fake","https://example.invalid","{}")
        val total = ToolCall("total","query_ledger","""{"start":"2026-12-01","end":"2026-12-31"}""")
        val categories = ToolCall("chart","query_ledger","""{"start":"2026-12-01","end":"2026-12-31","want":"category_share"}""")
        TurnLoop(repo,all,Model { turn,_,_ -> if (turn.roundCount == 0) calls(total,categories) else done }).run(first.conversationId, first.id)
        val task = repo.start("提醒我明天上午打印报告","fake","https://example.invalid",
            """{"structured":true}""",first.conversationId)
        val loop = TurnLoop(repo,all,Model { turn,history,definitions ->
            assertTrue(history.toString().contains("spend this month"))
            assertFalse(definitions.toString().contains("query_ledger"))
            if (turn.roundCount == 0) calls(total,categories,ToolCall("task","propose_task","""{"title":"打印报告"}"""))
            else calls(ToolCall("bad","render_message","{}"))
        },proposals)
        assertEquals("waiting_user",loop.run(task.conversationId, task.id).status)
        val pending = InteractionRepository(db).pending(first.conversationId).single()
        val id = proposals.ofTurn(task.conversationId, task.id).single().id
        cn.jkp.qingji.agent.interaction.InteractionCoordinator(db, proposals = proposals)
            .confirm(pending.conversationId, pending.id,setOf(id),pending.revision)
        assertNull(loop.run(task.conversationId, task.id).lastError)
        val messages = repo.messages(first.conversationId).first()
        val current = messages.filter { it.turnId == task.id }
        assertEquals(listOf("total","chart","task","bad"),current.mapNotNull { it.toolCallId })
        assertEquals(2,current.count { it.role == "tool" && it.payload.orEmpty().contains("无需查询账目") })
        assertTrue(current.none { it.payload.orEmpty().contains("expense_fen") })
        assertTrue(current.last().content.orEmpty().contains("待办已保存"))
        assertEquals("打印报告",tasks.observeTasks().first().single().title)
        // 旧回合的原始结果只在错误的回合中隐藏，同名调用 ID 不能跨回合误伤。
        val ids = cn.jkp.qingji.agent.loop.unrelatedReceipts(messages)
        assertEquals(current.filter { it.toolCallId in setOf("chart","total") }.map { it.id }.toSet(),ids)
    }

    @Test fun ledgerFollowUpAndExplicitMixedRequestKeepContext() = runBlocking {
        val first = repo.start("本月花了多少","fake","https://example.invalid","{}")
        TurnLoop(repo,tools,Model { _,_,_ -> done }).run(first.conversationId, first.id)
        for (input in listOf("那上个月呢","提醒我明天打印报告，顺便查本月支出","按刚才那笔给我添加待办")) {
            val t = repo.start(input,"fake","https://example.invalid","{}",first.conversationId)
            TurnLoop(repo,tools,Model { turn,history,definitions ->
                assertTrue(history.toString().contains("本月花了多少"))
                assertTrue(definitions.toString().contains("query_ledger"))
                if (turn.roundCount == 0) calls(ToolCall("lookup","query_ledger",
                    """{"start":"2026-11-01","end":"2026-11-30"}""")) else done
            }).run(t.conversationId, t.id)
            val rows = repo.messages(first.conversationId).first().filter { it.turnId == t.id }
            assertTrue(rows.any { it.role == "tool" && it.payload.orEmpty().contains("expense_fen") })
            assertTrue(unrelatedReceipts(rows).isEmpty())
        }
    }
}
