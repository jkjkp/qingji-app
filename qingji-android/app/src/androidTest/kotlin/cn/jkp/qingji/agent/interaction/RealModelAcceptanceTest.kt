package cn.jkp.qingji.agent.interaction

import cn.jkp.qingji.data.conversation.context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.LiveModel
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.settings.LlmKeyStore
import cn.jkp.qingji.data.settings.LlmRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.interaction.DecisionStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真实模型验收（默认不跑）。使用方式：
 * ./gradlew --offline :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=cn.jkp.qingji.agent.interaction.RealModelAcceptanceTest \
 *   -Pandroid.testInstrumentationRunnerArguments.realModel=1
 *
 * 只验证真实链路是否可用：模型能发起工具调用、确认能落到业务、交互回复不进模型上下文。
 * 不复述模型措辞，避免因措辞变化而误报。
 */
@RunWith(AndroidJUnit4::class)
class RealModelAcceptanceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val proposals = ProposalRepository(db)
    private val interactions = InteractionRepository(db)
    private val ledger = LedgerRepository(db)
    private val tasks = TaskRepository(db)
    private val coordinator = InteractionCoordinator(db, proposals = proposals)
    private val tools = ToolRegistry(readTools(tasks, ledger, SearchRepository(db)) + writeTools())
    // 模型配置与密钥在应用真实库里，业务写入用内存库，避免污染用户数据。
    private val settings = LlmRepository(QingjiDatabase.getInstance(ctx), LlmKeyStore(ctx))

    @Before fun seed() {
        assumeTrue("需要通过 realModel=1 显式开启", InstrumentationRegistry.getArguments().getString("realModel") == "1")
        runBlocking {
            ledger.addCategory("餐饮")
            ledger.addCategory("交通")
        }
    }

    @After fun close() = db.close()

    @Test fun realModelConfirmsAndWrites() = runBlocking {
        val selection = settings.observeCurrent().first()
        assumeTrue("未配置可用的模型与密钥", selection != null && !settings.apiKey(selection.provider.providerKey).isNullOrBlank())
        val chosen = requireNotNull(selection)
        val params = JSONObject().put("provider", chosen.provider.providerKey)
            .put("max", chosen.model.maxContext ?: 65536).put("support", chosen.model.toolSupport).put("real", true)

        var turn = repo.start("午饭花了35元", chosen.model.modelKey, chosen.provider.baseUrl, params.toString())
        val loop = TurnLoop(repo, tools, LiveModel(settings), proposals)
        var row = loop.run(turn.conversationId, turn.id)

        // 最多处理三次交互：确认提案或回答问卡，直到回合收尾。
        var guard = 0
        while (row.status != "terminal" && guard++ < 3) {
            val pending = interactions.pending(row.conversationId).firstOrNull() ?: break
            when {
                pending.type == "proposal" && pending.decisionStatus == DecisionStatus.Pending -> {
                    val ids = proposals.byBatch(pending.conversationId, requireNotNull(pending.batchId)).map { it.id }.toSet()
                    coordinator.confirm(pending.conversationId, pending.id, ids, pending.revision)
                }
                else -> coordinator.respond(pending.conversationId, pending.id, "餐饮")
            }
            row = loop.run(turn.conversationId, turn.id)
        }

        val applied = ledger.observeTotals(0, Long.MAX_VALUE).first().expense > 0 ||
            tasks.observeTasks().first().isNotEmpty()
        assertTrue("确认之后必须有真实业务写入，而不是只结束回合", applied)
        assertTrue("模型必须真的调用过工具", repo.messages(row.conversationId).first().any { it.role == "tool" })
        assertTrue("交互回复不能进入模型上下文",
            repo.context(row.conversationId).none { it.kind == "interaction_response" })
    }
}
