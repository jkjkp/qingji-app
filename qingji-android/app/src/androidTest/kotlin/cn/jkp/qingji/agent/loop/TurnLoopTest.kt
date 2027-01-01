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
                assertEquals(3,(0 until history.length()).count { history.getJSONObject(it).optString("role")=="tool" })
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
        assertEquals("waiting_user",limit.status)
        assertNotNull(limit.lastError)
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
            assertEquals(3,(0 until history.length()).count { history.getJSONObject(it).optString("role")=="tool" })
            done
        }).run(t.conversationId, t.id)
        assertEquals("terminal",result.status)
    }

    @Test fun cutoffAndAbort() = runBlocking {
        val t = start()
        val cut = TurnLoop(repo,tools,Model { _,_,_ -> calls(one).copy(finishReason="length") }).run(t.conversationId, t.id)
        assertEquals("terminal",cut.status)
        assertNotNull(cut.lastError)
        assertEquals(1,repo.messages(t.conversationId).first().size)
        val next = start()
        val ready = CompletableDeferred<Unit>()
        val job = launch { TurnLoop(repo,tools,Model { _,_,_ -> ready.complete(Unit); awaitCancellation() }).run(next.conversationId, next.id) }
        ready.await()
        job.cancelAndJoin()
        assertTrue(repo.turn(next.conversationId, next.id).abortRequested)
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
        assertTrue(repo.messages(t.conversationId).first().count { it.role=="user" }>1)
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

}
