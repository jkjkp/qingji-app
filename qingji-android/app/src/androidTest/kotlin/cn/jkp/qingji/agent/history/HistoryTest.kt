package cn.jkp.qingji.agent.history

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.tools.*
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.conversation.*
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.data.task.*
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.ui.chat.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.time.*

class HistoryTest {
    @get:Rule val compose = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx,QingjiDatabase::class.java).build()
    @After fun close() { db.close() }

    @Test fun pages() = runBlocking {
        val repo = TurnRepository(db)
        val turn = repo.start("测试","test","https://example.invalid","{}")
        repo.checkpoint(turn,"terminal",(1..48).map { JSONObject().put("role","assistant").put("content","第$it") })
        assertEquals(40,repo.recent(turn.conversationId,40).first().size)
        assertEquals("第48",repo.recent(turn.conversationId,40).first().first().content)
        assertEquals(49,repo.recent(turn.conversationId,80).first().size)
        repo.clear()
        assertTrue(repo.sessions().first().isEmpty())
    }

    @Test fun chartAndQuestion() = runBlocking {
        val ledger = LedgerRepository(db)
        val category = ledger.addCategory("餐饮")
        val at = LocalDate.of(2026,12,1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val id = ledger.save(null,LedgerInput("expense",false,"35",category,"午餐记录",at))
        val registry = ToolRegistry(readTools(TaskRepository(db),ledger,SearchRepository(db)))
        val args = """{"start":"2026-12-01","end":"2026-12-01","want":"category_share"}"""
        val result = registry.prepare(ToolCall("1","query_ledger",args)).run()
        assertEquals(ledger.observeCategoryAmounts(at,at+86400000).first().single().amount,
            result.getJSONObject("chart_spec").getJSONArray("points").getJSONObject(0).getLong("value"))
        val ask = """{"type":"ask_user","question":"哪一类？","options":[{"label":"早餐"},{"label":"午餐"}]}"""
        assertNull(question(ask.dropLast(1)))
        var chosen = ""
        var opened = 0L
        compose.setContent {
            androidx.compose.foundation.layout.Column {
                Answer(ask) { chosen=it }
                Observation(JSONObject().put("content",result.toString()).toString()) { _,record -> opened=record }
            }
        }
        compose.onNodeWithText("早餐").performClick()
        compose.onNodeWithText("1 条相关记录").performClick()
        compose.onNodeWithText("午餐记录").performClick()
        compose.onNodeWithTag("structured-pie").assertExists()
        compose.onNodeWithText("餐饮").assertExists()
        compose.onNodeWithText("¥35.00").assertExists()
        compose.onNodeWithText("100%").assertExists()
        assertEquals("早餐",chosen)
        assertEquals(id,opened)
    }
}
