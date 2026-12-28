package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.task.TaskRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ReadEvidenceTest {
    private val db=Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext,
        QingjiDatabase::class.java).build()
    private val tasks=TaskRepository(db)
    private val ledger=LedgerRepository(db)
    private val tools=ToolRegistry(readTools(tasks,ledger,SearchRepository(db),ideas=IdeaRepository(db))+writeTools())
    @After fun close() { db.close() }

    private suspend fun read(tool: String,args: String="{}"): ReadEvidence {
        val call=ToolCall("read",tool,args)
        val evidence=ReadEvidence(tools, java.time.LocalDate.of(2025, 6, 15))
        evidence.add(call.signature(),tools.prepare(call).run().toString())
        return evidence
    }

    @Test fun partialCompleteEmptyOtherDomainAndStale() = runBlocking {
        val input="核实待办一共有多少条"
        for (structured in listOf(false,true)) {
            val empty=read("query_tasks")
            assertTrue(empty.check(input,"有两条",structured)!!.getString("content").contains("没有匹配"))
            assertTrue(read("query_ideas").check(input,"没有",structured)!!.getString("content").contains("没有覆盖"))
        }
        tasks.create("甲","")
        val first=read("query_tasks")
        assertTrue(first.check(input,"没有待办",true)!!.getString("content").contains("1 条"))
        repeat(23) { tasks.create("乙$it","") }
        assertTrue(first.check(input,"1 条",false)!!.getString("content").contains("变化"))
        val big=read("query_tasks")
        val limited=big.check(input,"全部21条",false)!!.getString("content")
        assertTrue(limited,limited.contains("至少") && limited.contains("尚未核实"))
        val narrow=read("query_tasks","""{"keyword":"甲"}""")
        narrow.truncated=true
        assertTrue(narrow.check(input,"总共1条",true)!!.getString("content").contains("尚未核实"))
        val invalid=read("query_tasks","""{"section":"unknown"}""")
        assertTrue(invalid.check(input,"没有待办",false)!!.getString("content").contains("未成功"))
    }

    @Test fun scalarCannotReplaceAllHistoryWithASubset() = runBlocking {
        val args=listOf("""{"start":"2025-04-01","end":"2025-04-30"}""",
            """{"scope":"all","category":"书籍"}""", """{"scope":"all","keyword":"稿费"}""")
        for (call in args) for (structured in listOf(false,true)) {
            val msg=read("query_ledger",call).check("核实全部历史账目的总支出","全部历史没有支出",structured)
            assertTrue(msg.toString(),msg?.optString("content")?.contains("范围") == true)
        }
        val all=read("query_ledger","""{"scope":"all"}""")
        val msg=all.check("2025年4月的账目支出多少","没有支出",false)
        assertTrue(msg.toString(),msg?.optString("content")?.contains("范围")==true)
    }

    @Test fun categoryWithoutClassificationSuffixCannotWidenBatch() = runBlocking {
        val repo=TurnRepository(db)
        val writes=ProposalRepository(db)
        val ids=listOf("书籍","居住").map {
            ledger.save(null,LedgerInput("expense",false,"8",ledger.addCategory(it),"测试",1750000000039L,""))
        }
        suspend fun query(text:String): List<Long?> {
            val t=repo.start(text,"fixed","https://example.invalid","{}")
            TurnLoop(repo,tools,Model { _,_,_ -> error("需本地核实") },writes,offline=true).run(t.conversationId,t.id)
            return writes.ofTurn(t.conversationId,t.id).map { it.targetId }
        }
        assertEquals(listOf(ids.first()),query("补齐全部历史书籍账目的空标题"))
        assertTrue(query("补齐全部历史书籍和居住类账目的空标题").isEmpty())
        assertTrue(query("补齐全部历史未知类别账目的空标题").isEmpty())
    }
}
