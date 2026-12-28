package cn.jkp.qingji.agent.capture

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.recoverCaptures
import cn.jkp.qingji.agent.loop.*
import cn.jkp.qingji.agent.tools.*
import cn.jkp.qingji.agent.transport.*
import cn.jkp.qingji.data.conversation.*
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.data.settings.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import java.util.UUID

class CaptureTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test-queue-${UUID.randomUUID()}"
    private val root = java.io.File(ctx.cacheDir, name)
    private fun open() = Room.databaseBuilder(ctx,QingjiDatabase::class.java,name).build().also { it.sessionDirectory = root }
    private var db = open()
    private val repo get() = TurnRepository(db)
    private val proposals get() = ProposalRepository(db)
    private val tools = ToolRegistry(writeTools())
    private val text = "午饭 35 元，餐饮支出"
    private val received = mutableListOf<String>()
    private val extracted = CaptureModel(Model { _, history, schema ->
        received += history.getJSONObject(history.length() - 1).getString("content")
        assertEquals(0,schema.length())
        Completion.Success("""[{"kind":"entry","category":"餐饮","type":"expense","amount":"35"}]""",emptyList(),"stop")
    },listOf("餐饮"))
    private fun failed(code: String) = Model { _,_,_ -> Completion.Failure(code,"网络错误 $code") }
    private suspend fun begin(params: String = "{}") = repo.start(text,"fake","https://example.invalid",params)
    @After fun close() { db.close(); ctx.deleteDatabase(name); root.deleteRecursively() }

    @Test fun offlineReopenAndConfirm() = runBlocking {
        LedgerRepository(db).addCategory("餐饮")
        val turn = begin()
        val result = TurnLoop(repo,tools,failed("network"),proposals,fallback=extracted).run(turn.conversationId, turn.id)
        assertEquals("waiting_user",result.status)
        db.close()
        db = open()
        assertEquals(text,repo.queue().first().single().rawText)
        val loop = TurnLoop(repo,tools,failed("network"),proposals,fallback=extracted)
        loop.run(turn.conversationId, turn.id)
        val card = proposals.cards(turn.conversationId, turn.id).first().single()
        assertTrue(repo.queue().first().isEmpty())
        proposals.resolve(card.conversationId, card.batchId!!,setOf(card.id))
        assertEquals("terminal",loop.run(turn.conversationId, turn.id).status)
        db.close()
        db = open()
        proposals.resolve(card.conversationId, card.batchId,setOf(card.id))
        assertEquals(3500L,LedgerRepository(db).observeTotals(0,Long.MAX_VALUE).first().expense)
    }

    @Test fun consecutiveOfflineMessagesSurviveReopenAndRecoverIndividually() = runBlocking {
        LedgerRepository(db).addCategory("餐饮")
        val inputs = listOf(text, "晚餐 35 元", text)
        val first = begin()
        val cid = first.conversationId
        val ids = inputs.mapIndexed { index, raw ->
            val turn = if (index == 0) first else repo.start(raw, first.model, first.endpoint, "{}", cid)
            repo.defer(turn, "网络不可用").id
        }
        db.close()
        db = open()
        assertEquals(inputs, repo.messages(cid).first().filter { it.role == "user" }.map { it.content })
        assertEquals(inputs, repo.queue().first().map { it.rawText })
        assertEquals(ids, repo.pending().map { it.id })
        val loop = TurnLoop(repo, tools, failed("network"), proposals, fallback = extracted)
        val recovery = async {
            recoverCaptures(repo) { row -> loop.run(row.conversationId, row.id) }
        }
        for ((index, id) in ids.withIndex()) {
            val card = withTimeout(5000) { proposals.cards(cid, id).first { it.isNotEmpty() }.single() }
            assertEquals(id, repo.latest(cid).first()!!.id)
            assertEquals(inputs.take(index + 1), received)
            assertEquals(inputs.drop(index + 1), repo.queue().first().map { it.rawText })
            assertTrue(runCatching { repo.start("不能绕过确认", first.model, first.endpoint, "{}", cid) }.isFailure)
            proposals.resolve(cid, card.batchId!!, setOf(card.id))
            assertEquals("terminal", loop.run(cid, id).status)
        }
        withTimeout(5000) { recovery.await() }
        assertEquals(inputs, received)
        assertTrue(repo.pending().isEmpty())
        assertEquals(10500L, LedgerRepository(db).observeTotals(0, Long.MAX_VALUE).first().expense)
    }

    @Test fun confirmationBlocksOnlyItsOwnConversationAndRetryKeepsQueueIdentity() = runBlocking {
        LedgerRepository(db).addCategory("餐饮")
        val first = begin()
        val cid = first.conversationId
        repo.defer(first, "网络不可用")
        val second = repo.start("下一条", first.model, first.endpoint, "{}", cid)
        repo.defer(second, "网络不可用")
        val other = begin()
        repo.defer(other, "网络不可用")
        val loop = TurnLoop(repo, tools, failed("network"), proposals, fallback = extracted)
        loop.run(cid, first.id)
        val queued = repo.queue().first()
        val order = mutableListOf<String>()
        withTimeout(5000) {
            recoverCaptures(repo) { row ->
                order += row.conversationId
                repo.defer(row, "网络仍不可用")
                if (row.conversationId == other.conversationId) {
                    assertTrue(proposals.waiting(cid, first.id))
                    proposals.abandon(cid)
                }
            }
        }
        assertEquals(listOf(other.conversationId, cid), order)
        assertEquals(queued.map { it.id }, repo.queue().first().map { it.id })
        assertEquals(second.id, repo.latest(cid).first()!!.id)
        repo.deleteSession(cid)
        assertEquals(text, repo.queue().first().single().rawText)
    }

    @Test fun noToolsAndHttpFailures() = runBlocking {
        LedgerRepository(db).addCategory("餐饮")
        for (code in listOf("rejected","server_error","unauthorized","none")) {
            val t = begin(if (code=="none") """{"support":"none"}""" else "{}")
            TurnLoop(repo,tools,failed(code),proposals,fallback=extracted).run(t.conversationId, t.id)
            if (code=="unauthorized") assertEquals(text,repo.queue().first().single().rawText)
            else assertEquals(1,proposals.cards(t.conversationId, t.id).first().size)
        }
    }

    @Test fun liveTextOnly() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveCapture") == "true")
        val settings = LlmRepository(QingjiDatabase.getInstance(ctx),LlmKeyStore(ctx))
        val s = checkNotNull(settings.observeCurrent().first())
        LedgerRepository(db).addCategory("餐饮")
        val params = org.json.JSONObject().put("provider",s.provider.providerKey).put("support","none")
        val t = repo.start(text,s.model.modelKey,s.provider.baseUrl,params.toString())
        val result = TurnLoop(repo,tools,failed("no tools"),proposals,fallback=CaptureModel(LiveModel(settings),listOf("餐饮"))).run(t.conversationId, t.id)
        assertNull(result.lastError)
        val card = proposals.cards(t.conversationId, t.id).first().single()
        proposals.resolve(card.conversationId, card.batchId!!,setOf(card.id))
        assertEquals(3500L,LedgerRepository(db).observeTotals(0,Long.MAX_VALUE).first().expense)
    }
}
