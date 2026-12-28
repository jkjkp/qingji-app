package cn.jkp.qingji.agent.interaction

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 异常与替代路径：新消息作废旧卡、进程恢复补执行、有授权卡时禁用快捷追问。 */
@RunWith(AndroidJUnit4::class)
class InteractionRecoveryTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val proposals = ProposalRepository(db)
    private val tasks = TaskRepository(db)
    private val interactions = InteractionRepository(db)
    private val ledger = LedgerRepository(db)
    private val coordinator = InteractionCoordinator(db, proposals = proposals)
    private val tools = ToolRegistry(writeTools())
    private val model = Model { turn, _, _ ->
        if (turn.roundCount == 0) Completion.Success("", listOf(ToolCall("c1", "propose_task", """{"title":"复核账单"}""")), "tool_calls")
        else Completion.Success("ok", emptyList(), "stop")
    }

    @Before fun seed() { runBlocking { ledger.addCategory("餐饮") } }
    @After fun close() = db.close()

    private lateinit var cid: String
    private suspend fun waiting(): Long {
        val turn = repo.start("加一条待办", "test", "https://example.invalid", "{}")
        assertEquals("waiting_user", TurnLoop(repo, tools, model, proposals).run(turn.conversationId, turn.id).status)
        cid = turn.conversationId
        return turn.id
    }

    private suspend fun card(turnId: Long) = interactions.byTurn(cid, turnId).single()

    @Test fun newMessageSupersedesWaitingCard() = runBlocking {
        val turnId = waiting()
        val row = card(turnId)
        coordinator.abandon(repo.turn(cid, turnId).conversationId)

        assertEquals("terminal", repo.turn(cid, turnId).status)
        assertEquals(DecisionStatus.Superseded, requireNotNull(interactions.find(row.conversationId, row.id)).decisionStatus)
        assertTrue(proposals.ofTurn(cid, turnId).all { it.status == "superseded" })
        // 旧回合收尾后，新消息可以正常开启新回合。
        val next = repo.start("改成别的", "test", "https://example.invalid", "{}", repo.turn(cid, turnId).conversationId)
        assertNotNull(next)
        assertTrue(tasks.observeTasks().first().isEmpty())
    }

    @Test fun recoverExecutesDecisionSavedBeforeCrash() = runBlocking {
        val turnId = waiting()
        val row = card(turnId)
        val item = proposals.byBatch(row.conversationId, requireNotNull(row.batchId)).single()
        // 模拟事务 A 已提交、事务 B 尚未执行的崩溃点。
        db.sessions.store.write(cid) {
            interactions.decideIn(this, row.id, "CONFIRM", setOf(item.id), row.revision, null, "button")
        }
        assertEquals(ExecutionStatus.Queued, requireNotNull(interactions.find(row.conversationId, row.id)).executionStatus)

        coordinator.recover()

        assertEquals("复核账单", tasks.observeTasks().first().single().title)
        val recovered = requireNotNull(interactions.find(row.conversationId, row.id))
        assertEquals(ExecutionStatus.Succeeded, recovered.executionStatus)
        assertEquals(1, repo.messages(recovered.conversationId).first().count { it.kind == "interaction_response" })
    }

    @Test fun quickReplyIsBlockedWhileCardPending() = runBlocking {
        val turnId = waiting()
        val conversation = repo.turn(cid, turnId).conversationId
        val raw = """{"type":"quick_reply","items":[{"id":"a","label":"看本周账"},{"id":"b","label":"看预算"}]}"""
        val id = interactions.addWidget(db, SessionMessage(
            conversationId = conversation, turnId = turnId, seq = repo.lastSeq(conversation) + 1,
            role = "assistant", kind = "message", status = "complete", content = raw,
            createTime = 1, updateTime = 1,
        ))
        val quick = id.single()

        val outcome = coordinator.respond(quick.conversationId, quick.id, "看本周账")
        assertTrue(outcome is InteractionOutcome.Failed)
        assertEquals(DecisionStatus.Pending, requireNotNull(interactions.find(quick.conversationId, quick.id)).decisionStatus)
        assertTrue(repo.messages(conversation).first().none { it.kind == "interaction_response" })
    }
}
