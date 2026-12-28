package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.settings.LlmKeyStore
import cn.jkp.qingji.data.settings.LlmRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.ui.chat.modelBlocks
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/**
 * 真实模型的结构化展示验收（默认跳过）：
 * ./gradlew --offline :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=cn.jkp.qingji.agent.loop.StructuredRealModelTest \
 *   -Pandroid.testInstrumentationRunnerArguments.structuredReal=1
 *
 * 业务库用内存库，模型配置与密钥来自应用真实设置；只验证真实查询后能返回可校验的展示。
 */
@RunWith(AndroidJUnit4::class)
class StructuredRealModelTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val proposals = ProposalRepository(db)
    private val interactions = cn.jkp.qingji.data.conversation.InteractionRepository(db)
    private val coordinator = cn.jkp.qingji.agent.interaction.InteractionCoordinator(db, proposals = proposals)
    private val ledger = LedgerRepository(db)
    private val tasks = TaskRepository(db)
    private val tools = ToolRegistry(readTools(tasks, ledger, SearchRepository(db)) + writeTools())
    private val settings = LlmRepository(QingjiDatabase.getInstance(ctx), LlmKeyStore(ctx))
    private val displays = mutableListOf<DisplayMessage>()
    private val catalogs = mutableListOf<RenderCatalog?>()

    @Before fun seed() {
        assumeTrue("需要通过 structuredReal=1 显式开启",
            InstrumentationRegistry.getArguments().getString("structuredReal") == "1")
        runBlocking {
            val food = ledger.addCategory("餐饮")
            val at = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            ledger.save(null, LedgerInput("expense", false, "75", food, "早餐", at))
            ledger.save(null, LedgerInput("expense", false, "25", food, "午餐", at))
        }
    }

    @After fun close() = db.close()

    @Test fun realModelQueriesThenRendersDisplay() = runBlocking {
        val selection = settings.observeCurrent().first()
        assumeTrue("未配置可用的模型与密钥",
            selection != null && !settings.apiKey(selection.provider.providerKey).isNullOrBlank())
        val chosen = requireNotNull(selection)
        val params = JSONObject().put("provider", chosen.provider.providerKey)
            .put("max", chosen.model.maxContext ?: 65536)
            .put("support", chosen.model.toolSupport)
            .put("real", true)
            .put("structured", true)
        val turn = repo.start("这个月钱花在哪儿了", chosen.model.modelKey, chosen.provider.baseUrl, params.toString())
        val loop = TurnLoop(repo, tools, LiveModel(settings), proposals,
            display = { message, catalog -> displays += message; catalogs += catalog })
        val row = loop.run(turn.conversationId, turn.id)

        assertTrue("真实模型应返回可校验的展示，实际状态 ${row.status}", displays.isNotEmpty())
        val catalog = requireNotNull(catalogs.single())
        assertTrue("目录应带本地 SQL 汇总", catalog.values["summary"].orEmpty().contains("100.00"))
        assertTrue("展示应包含数据组件", displays.single().modelBlocks().isNotEmpty())
        assertTrue("查询回合不应产生业务写入",
            ledger.observeEntries(0, Long.MAX_VALUE).first().size == 2)
    }

    @Test fun realModelStructuredEntryWritesOnce() = runBlocking {
        settle("午饭花了35元，类别餐饮") { total ->
            // 种子已有 100.00，新增一笔 35.00 后恰好 135.00。
            assertTrue("记账应恰好写入一笔，实际 $total", total == 13_500L)
        }
    }

    @Test fun realModelStructuredTaskWritesOnce() = runBlocking {
        settle("明天上午十点提醒我开会") {
            assertTrue("待办应写入一条", tasks.observeTasks().first().size == 1)
        }
    }

    private suspend fun settle(prompt: String, verify: suspend (Long) -> Unit) {
        val selection = settings.observeCurrent().first()
        assumeTrue("未配置可用的模型与密钥",
            selection != null && !settings.apiKey(selection.provider.providerKey).isNullOrBlank())
        val chosen = requireNotNull(selection)
        val params = JSONObject().put("provider", chosen.provider.providerKey)
            .put("max", chosen.model.maxContext ?: 65536)
            .put("support", chosen.model.toolSupport)
            .put("real", true)
            .put("structured", true)
        var turn = repo.start(prompt, chosen.model.modelKey, chosen.provider.baseUrl, params.toString())
        val loop = TurnLoop(repo, tools, LiveModel(settings), proposals)
        var row = loop.run(turn.conversationId, turn.id)
        var guard = 0
        while (row.status != "terminal" && guard++ < 3) {
            val pending = interactions.pending(row.conversationId).firstOrNull() ?: break
            if (pending.type == "proposal") {
                val ids = proposals.byBatch(pending.conversationId, requireNotNull(pending.batchId)).map { it.id }.toSet()
                coordinator.confirm(pending.conversationId, pending.id, ids, pending.revision)
            } else {
                coordinator.respond(pending.conversationId, pending.id, "餐饮")
            }
            row = loop.run(turn.conversationId, turn.id)
        }
        verify(ledger.observeTotals(0, Long.MAX_VALUE).first().expense)
    }

    @Test fun realFollowUpThenSwitchToReminder() = runBlocking {
        val selection = settings.observeCurrent().first()
        assumeTrue(selection != null && !settings.apiKey(selection.provider.providerKey).isNullOrBlank())
        val chosen = requireNotNull(selection)
        val params = JSONObject().put("provider", chosen.provider.providerKey)
            .put("max", chosen.model.maxContext ?: 65536).put("support", chosen.model.toolSupport)
            .put("real", true).put("structured", true).toString()
        var cid: String? = null
        val loop = TurnLoop(repo, tools, LiveModel(settings), proposals)
        suspend fun ask(input: String): Long {
            val t = repo.start(input, chosen.model.modelKey, chosen.provider.baseUrl, params, cid)
            cid = t.conversationId
            loop.run(t.conversationId, t.id)
            return t.id
        }
        val month = ask("spend this month")
        val previous = ask("那上个月呢")
        val history = repo.messages(requireNotNull(cid)).first()
        val today = LocalDate.now().withDayOfMonth(1)
        for ((id, date) in listOf(month to today, previous to today.minusMonths(1))) {
            assertTrue("查询区间没有接续",history.any { it.turnId == id && it.role == "assistant" &&
                it.payload.orEmpty().contains("query_ledger") && it.payload.orEmpty().contains(date.toString()) })
            assertTrue(history.any { it.turnId == id && it.role == "tool" && it.payload.orEmpty().contains("expense_fen") })
        }
        val reminder = ask("提醒我明天上午打印报告")
        val pending = interactions.pending(requireNotNull(cid)).single()
        assertTrue(pending.type == "proposal" && pending.turnId == reminder)
        val task = proposals.ofTurn(requireNotNull(cid), reminder).single()
        assertTrue(task.tool == "propose_task")
        coordinator.confirm(pending.conversationId, pending.id, setOf(task.id), pending.revision)
        val finished = loop.run(requireNotNull(cid), reminder)
        assertTrue(finished.status == "terminal" && finished.lastError == null)
        val rows = repo.messages(requireNotNull(cid)).first().filter { it.turnId == reminder }
        assertTrue(rows.none { it.payload.orEmpty().contains("expense_fen") || it.payload.orEmpty().contains("chart_spec") })
        assertTrue(rows.none { it.role == "assistant" && it.payload.orEmpty().contains("query_ledger") })
        val saved = tasks.observeTasks().first().single()
        assertTrue(saved.title.contains("打印报告"))
        val edit = ask("打印报告的时间定在10点")
        val proposal = proposals.ofTurn(requireNotNull(cid), edit).single()
        assertTrue(proposal.tool == "propose_edit" && proposal.targetId == saved.id)
        assertTrue(proposal.payload.contains("10:00"))
        assertTrue(tasks.observeTasks().first().single() == saved)
        assertTrue(repo.messages(requireNotNull(cid)).first().none {
            it.turnId == edit && it.payload.orEmpty().contains("expense_fen")
        })
        assertTrue(ledger.observeEntries(0, Long.MAX_VALUE).first().size == 2)
    }
}
