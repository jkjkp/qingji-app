package cn.jkp.qingji.agent.tools

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.activity.ActivityRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.data.search.SearchRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ReadToolsTest {
    @Test fun readOnlyQueries() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        try {
            val tasks = TaskRepository(db)
            val ledger = LedgerRepository(db)
            val ideas = IdeaRepository(db)
            val activity = ActivityRepository(db)
            val tools = ToolRegistry(readTools(tasks, ledger, SearchRepository(db), ideas = ideas, activity = activity))
            suspend fun call(name: String, args: String) = tools.prepare(ToolCall("1",name,args)).run()
            assertEquals(6, tools.definitions().length())
            for ((name,args) in listOf("other" to "{}", "search" to "{}", "query_tasks" to "{", "search" to """{"keyword":5}""",
                "query_tasks" to """{"section":"bad"}""", "query_ledger" to """{"start":"2025-02-29","end":"2026-01-01"}""")) {
                assertTrue(call(name,args).has("error"))
            }
            assertEquals(0,call("query_tasks","{}").getJSONArray("items").length())
            repeat(21) { tasks.create("测试记录$it","") }
            val args = org.json.JSONObject().put("section","未安排")
            val first = call("query_tasks",args.toString())
            assertEquals(0,first.getJSONArray("items").length())
            args.put("result_handle", first.getString("result_handle"))
            val page = call("query_tasks",args.toString())
            assertEquals(20,page.getJSONArray("refs").length())
            args.put("result_handle",page.getString("result_handle"))
            assertEquals(1,call("query_tasks",args.toString()).getJSONArray("items").length())
            assertTrue(call("query_tasks",args.put("section","今天").toString()).has("error"))
            assertEquals(1,call("search","""{"keyword":"测试记录20","kind":"TODO"}""").getJSONArray("items").length())
            val id = ledger.addCategory("测试支出")
            val at = LocalDate.parse("2026-12-01").atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            ledger.save(null,LedgerInput("expense",false,"1.23",id,"咖啡",at,"下午茶"))
            ledger.save(null,LedgerInput("expense",false,"2",ledger.addCategory("其他测试"),"地铁",at))
            val totals = call("query_ledger","""{"start":"2026-12-01","end":"2026-12-01","category":"测试支出"}""")
            assertEquals(123L,totals.getLong("expense_fen"))
            assertEquals(1,totals.getInt("count"))
            val filtered = call("query_ledger","""{"start":"2026-12-01","end":"2026-12-01","keyword":"咖啡","sort":"amount_desc"}""")
            assertEquals(123L, filtered.getLong("expense_fen"))
            assertEquals(1, filtered.getInt("count"))
            val tea = call("query_ledger","""{"start":"2026-12-01","end":"2026-12-01","keyword":"下午茶"}""")
            assertEquals(123L, tea.getLong("expense_fen"))
            val item = tea.getJSONArray("items").getJSONObject(0)
            assertEquals("下午茶", item.getString("title"))
            assertEquals("咖啡", item.getString("note"))

            val doneTaskId = tasks.create("完成洗牙", "")
            tasks.setCompleted(doneTaskId, true)
            val today = LocalDate.now().toString()
            val doneTasks = call("query_tasks", """{"section":"已完成","start":"$today","end":"$today","date_field":"completed"}""")
            assertEquals(1, doneTasks.getInt("count"))
            assertEquals(today, doneTasks.getJSONArray("items").getJSONObject(0).getString("completed_date"))

            ideas.save(null, IdeaInput("做一个轻量复盘功能", at, emptySet(), listOf("产品")))
            val ideaRes = call("query_ideas", """{"start":"2026-12-01","end":"2026-12-01","tag":"产品"}""")
            assertEquals(1, ideaRes.getInt("count"))
            assertEquals("做一个轻量复盘功能", ideaRes.getJSONArray("items").getJSONObject(0).getString("content"))

            val overview = call("query_overview", """{"start":"2026-12-01","end":"$today"}""")
            assertTrue(overview.getBoolean("overview"))
            assertEquals(1, overview.getInt("completed_task_count"))
            assertEquals(1, overview.getInt("idea_count"))
            assertEquals(323L, overview.getJSONObject("ledger").getLong("expense_fen"))
        } finally { db.close() }
    }
}
