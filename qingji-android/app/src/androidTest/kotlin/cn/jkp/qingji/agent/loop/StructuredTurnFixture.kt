package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.task.TaskRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import java.time.LocalDate

abstract class StructuredTurnFixture {
    protected val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    protected val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    protected val repo = TurnRepository(db)
    protected val proposals = ProposalRepository(db)
    protected val interactions = InteractionRepository(db)
    protected val ledger = LedgerRepository(db)
    protected val tasks = TaskRepository(db)
    protected val tools = ToolRegistry(readTools(tasks, ledger, SearchRepository(db)) + writeTools())
    protected val displays = mutableListOf<DisplayMessage>()
    protected val catalogs = mutableListOf<RenderCatalog?>()
    protected val today = LocalDate.now()
    protected val params = JSONObject().put("structured", true).toString()

    @Before fun seed() {
        runBlocking {
            val food = ledger.addCategory("餐饮")
            val traffic = ledger.addCategory("交通")
            val at = today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            ledger.save(null, LedgerInput("expense", false, "75", food, "早餐", at))
            ledger.save(null, LedgerInput("expense", false, "25", traffic, "地铁", at))
            tasks.create("开会", "")
        }
    }

    @After fun close() = db.close()

    protected fun start(): AgentTurnEngine {
        val turn = runBlocking { repo.start("这个月钱花在哪儿了", "test", "https://example.invalid", params) }
        return AgentTurnEngine(turn.conversationId, turn.id)
    }

    protected fun displayModel(engine: AgentTurnEngine) = Model { _, _, _ ->
        when (engine.turn().roundCount) {
            0 -> Completion.Success("", listOf(
                ToolCall("q1", "query_ledger", """{"start":"$today","end":"$today","want":"category_share"}"""),
                ToolCall("q2", "query_tasks", "{}"),
            ), "tool_calls")
            else -> Completion.Success("", listOf(ToolCall("r1", "render_message", DISPLAY)), "tool_calls")
        }
    }

    protected inner class AgentTurnEngine(val session: String, val turnId: Long) {
        suspend fun run(model: Model) = TurnLoop(repo, tools, model, proposals,
            display = { message, catalog -> displays += message; catalogs += catalog }).run(session, turnId)

        fun turn() = runBlocking { requireNotNull(repo.turn(session, turnId)) }
        fun messages() = runBlocking { repo.messages(turn().conversationId).first() }
        fun cid() = session
    }

    protected companion object {
        /** 现场 164 号回合的模型输出形态：块对象嵌进 parts 且缺闭合括号。 */
        const val MALFORMED = """{"version":1,"blocks":[{"type":"text","style":"body","parts":[
            {"text":"说实话，不太贴切。"},
            {"type":"text","style":"body","parts":[{"text":"现有 7 个分类里，它更接近这几个："}]}]}"""

        const val DISPLAY = """{"version":1,"blocks":[
            {"type":"text","style":"body","parts":[{"value":"summary"}]},
            {"type":"metric","source":"spend"},
            {"type":"table","source":"categories","columns":["name","amount"]}
        ]}"""

        const val PLAIN = """{"version":1,"blocks":[
            {"type":"text","style":"body","parts":[{"text":"下面是 C 语言实现的快速排序："}]},
            {"type":"text","style":"code","parts":[{"text":"#include <stdio.h>\n\nstatic void swap(int *a, int *b) {\n    int t = *a;\n    *a = *b;\n    *b = t;\n}"}]},
            {"type":"list","ordered":false,"items":["平均 O(n log n)","最坏 O(n²)"]}
        ]}"""
    }
}
