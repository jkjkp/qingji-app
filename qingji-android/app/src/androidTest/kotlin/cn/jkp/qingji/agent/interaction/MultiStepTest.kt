package cn.jkp.qingji.agent.interaction

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.data.search.SearchRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 多步复合任务：确认之后模型拿到的是工具结果而不是伪造的用户消息，
 * 可以继续调用查询工具，再给出最终答复。
 */
@RunWith(AndroidJUnit4::class)
class MultiStepTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val proposals = ProposalRepository(db)
    private val tasks = TaskRepository(db)
    private val interactions = InteractionRepository(db)
    private val ledger = LedgerRepository(db)
    private val coordinator = InteractionCoordinator(db, proposals = proposals)
    private val tools = ToolRegistry(readTools(tasks, ledger, SearchRepository(db)) + writeTools())
    private val rounds = mutableListOf<JSONArray>()

    private val model = Model { turn, history, _ ->
        rounds += JSONArray(history.toString())
        when (turn.roundCount) {
            0 -> Completion.Success("", listOf(ToolCall("c1", "propose_task", """{"title":"复核账单"}""")), "tool_calls")
            1 -> Completion.Success("", listOf(ToolCall("c2", "query_tasks", """{"section":"常规"}""")), "tool_calls")
            else -> Completion.Success("已经记下并核对过了", emptyList(), "stop")
        }
    }

    @Before fun seed() { runBlocking { ledger.addCategory("餐饮") } }
    @After fun close() = db.close()

    @Test fun confirmLetsModelContinueWithToolResults() = runBlocking {
        val turn = repo.start("帮我加一条待办再看下当前待办", "test", "https://example.invalid", "{}")
        val waiting = TurnLoop(repo, tools, model, proposals).run(turn.conversationId, turn.id)
        assertEquals("waiting_user", waiting.status)

        val card = interactions.pending(turn.conversationId).single()
        val item = proposals.byBatch(card.conversationId, requireNotNull(card.batchId)).single()
        assertTrue(coordinator.confirm(card.conversationId, card.id, setOf(item.id), card.revision) is InteractionOutcome.Continue)

        val done = TurnLoop(repo, tools, model, proposals).run(turn.conversationId, turn.id)
        assertEquals("terminal", done.status)

        // 第二次模型调用的历史：用户原话 → assistant(tool_calls) → tool 结果，且没有「确认添加待办」。
        val afterConfirm = rounds[1]
        val roles = (0 until afterConfirm.length()).map { afterConfirm.getJSONObject(it).getString("role") }
        assertEquals(listOf("user", "assistant", "tool"), roles)
        assertFalse(afterConfirm.toString().contains("确认添加待办"))
        assertTrue(afterConfirm.getJSONObject(2).getString("content").contains("done"))

        // 第三次调用带上了查询结果，说明确认之后的工具链是连续的。
        val last = rounds.last().toString()
        assertTrue(last.contains("query_tasks"))
        assertEquals("复核账单", tasks.observeTasks().first().single().title)
        assertEquals("succeeded", requireNotNull(interactions.find(card.conversationId, card.id)).executionStatus)
        assertEquals(1, repo.messages(turn.conversationId).first().count { it.kind == "interaction_response" })
    }
}
