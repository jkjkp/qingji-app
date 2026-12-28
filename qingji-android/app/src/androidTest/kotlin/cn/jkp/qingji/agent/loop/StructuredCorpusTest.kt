package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.structured.RenderOutcome
import cn.jkp.qingji.agent.structured.RenderDecoder
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.settings.LlmKeyStore
import cn.jkp.qingji.data.settings.LlmRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * R8 复跑 R1 的 60 例输入（默认跳过，需 r1Corpus=1）。
 * 用生产提示词与固定目录调用真实模型，只校验展示结构，不执行业务工具、不写业务数据。
 */
@RunWith(AndroidJUnit4::class)
class StructuredCorpusTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val settings = LlmRepository(QingjiDatabase.getInstance(ctx), LlmKeyStore(ctx))

    @Before fun gate() {
        assumeTrue("需要通过 r1Corpus=1 显式开启",
            InstrumentationRegistry.getArguments().getString("r1Corpus") == "1")
    }

    @After fun close() = db.close()

    @Test fun replaySixtyInputsAgainstProductionPrompt() = runBlocking {
        val selection = settings.observeCurrent().first()
        assumeTrue("未配置可用的模型与密钥",
            selection != null && !settings.apiKey(selection.provider.providerKey).isNullOrBlank())
        val chosen = requireNotNull(selection)
        val params = JSONObject().put("provider", chosen.provider.providerKey)
            .put("max", chosen.model.maxContext ?: 65536)
            .put("support", chosen.model.toolSupport)
            .put("structured", true)
            .toString()
        val inputs = InstrumentationRegistry.getInstrumentation().context.assets
            .open("cases.tsv").bufferedReader().use { it.readLines() }
            .drop(1).filter { it.isNotBlank() }.map { it.split('\t')[1] }
        assertEquals(60, inputs.size)

        var received = 0
        var ready = 0
        var consecutive = 0
        val failures = mutableListOf<String>()
        for ((index, input) in inputs.withIndex()) {
            val history = history(input)
            val turn = repo.start(input, chosen.model.modelKey, chosen.provider.baseUrl, params)
            val completion = LiveModel(settings).reply(turn, history, JSONArray())
            if (completion is Completion.Failure) {
                if (++consecutive >= 3) break
                continue
            }
            consecutive = 0
            received++
            val catalog = requireNotNull(StructuredTurnSupport.catalog(history))
            when (RenderDecoder.decode(completion as Completion.Success, catalog, StructuredTurnSupport.allowed(catalog))) {
                is RenderOutcome.Ready -> ready++
                else -> failures += (index + 1).toString()
            }
        }
        File(ctx.cacheDir, "r8-corpus.txt").writeText("received=$received ready=$ready failures=$failures")
        assertEquals("应收到全部 60 次响应", 60, received)
        assertTrue("结构通过 $ready/60，偏低", ready >= 30)
    }

    private fun history(input: String): JSONArray = JSONArray()
        .put(JSONObject().put("role", "user").put("content", input))
        .put(JSONObject().put("role", "assistant").put("content", "").put("tool_calls", JSONArray().put(
            JSONObject().put("id", "q1").put("type", "function")
                .put("function", JSONObject().put("name", "query_ledger").put("arguments", "{}")),
        )))
        .put(JSONObject().put("role", "tool").put("tool_call_id", "q1").put("content", LEDGER))

    private companion object {
        const val LEDGER = """{"expense_fen":10000,"income_fen":0,"net_fen":10000,"count":2,
        "items":[{"kind":"LEDGER","id":1,"title":"早餐","amount_fen":7500,"category":"餐饮"},
        {"kind":"LEDGER","id":2,"title":"地铁","amount_fen":2500,"category":"交通"}],
        "chart_spec":{"type":"bar","unit":"cent","label":"分类净支出",
        "points":[{"label":"餐饮","value":7500},{"label":"交通","value":2500}]}}"""
    }
}
