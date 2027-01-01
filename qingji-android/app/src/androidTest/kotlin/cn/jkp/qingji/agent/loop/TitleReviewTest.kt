package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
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
import org.junit.Assert.*
import org.junit.Test

class TitleReviewTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val writes = ProposalRepository(db)
    private val ledger = LedgerRepository(db)
    private val category by lazy { runBlocking { ledger.addCategory("家用") } }
    private val tools = ToolRegistry(readTools(TaskRepository(db),ledger,SearchRepository(db))+writeTools())
    private val local = Model { _,_,_ -> error("核实不应依赖网络") }
    private suspend fun add(note: String, title: String = "", id: Long? = null) =
        ledger.save(id, LedgerInput("expense",false,"10.35",category,note,1750000000039L,title))
    @After fun close() = db.close()

    private suspend fun review(query: JSONObject): JSONObject {
        val options = JSONObject().put("localReview",JSONObject().put("query",query))
        val row = repo.start("复查标题","fixed","https://example.invalid",options.toString())
        val end = TurnLoop(repo,tools,local,writes,offline=true).run(row.conversationId,row.id)
        assertEquals("terminal",end.status)
        assertTrue(writes.ofTurn(row.conversationId,row.id).isEmpty())
        return JSONObject(repo.messages(row.conversationId).first().last().payload!!)
    }

    @Test fun localRecheckPreservesMissingTitlesAndScope() = runBlocking {
        add("买书")
        add("早餐","豆浆")
        val query = JSONObject().put("scope","all")
        val result = review(query)
        assertTrue(result.has("titleReview"))
        assertTrue(result.getString("content").contains("1"))
        assertEquals(result.getString("content"),review(query).getString("content"))
    }

    @Test fun invalidLocalScopeReturnsRetryWithoutModelOrWrite() = runBlocking {
        assertTrue(review(JSONObject().put("scope","bad")).getString("content").contains("无法核实"))
    }
}
