package cn.jkp.qingji.agent.interaction

import cn.jkp.qingji.data.conversation.context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.askTool
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.task.TaskRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 点击确认/取消的完整链路：先落用户决定，再执行业务，且只执行一次。 */
@RunWith(AndroidJUnit4::class)
class InteractionTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val proposals = ProposalRepository(db)
    private val ledger = LedgerRepository(db)
    private val tasks = TaskRepository(db)
    private val interactions = InteractionRepository(db)
    private val coordinator = InteractionCoordinator(db, proposals = proposals)
    private val book = ToolCall("1", "propose_entry", """{"type":"expense","amount":"35","category":"餐饮"}""")
    private val call = ToolCall("2", "propose_task", """{"title":"复核账单"}""")
    private val tools = ToolRegistry(writeTools() + listOf(askTool()))

    @Before fun seed() { runBlocking { ledger.addCategory("餐饮") } }
    @After fun close() = db.close()

    private fun loop(vararg calls: ToolCall) = TurnLoop(repo, tools, Model { turn, _, _ ->
        if (turn.roundCount == 0) Completion.Success("", calls.toList(), "tool_calls")
        else Completion.Success("ok", emptyList(), "stop")
    }, proposals)

    private suspend fun waiting(vararg calls: ToolCall): SessionTurn {
        val turn = repo.start("测试", "test", "https://example.invalid", "{}")
        val row = loop(*calls).run(turn.conversationId, turn.id)
        assertEquals("waiting_user", row.status)
        return row
    }

    private suspend fun card(turn: SessionTurn): SessionInteraction =
        interactions.pending(turn.conversationId).single()

    private suspend fun proposalOf(row: SessionInteraction) = proposals.byBatch(row.conversationId, requireNotNull(row.batchId)).single()

    @Test fun pausedTurnDecisionIsRecordedOnlyOnce() = runBlocking {
        val start = repo.start("继续查账", "test", "https://example.invalid", "{}")
        val paused = repo.checkpoint(start, "waiting_user", error = "已处理 7 步，是否继续？")
        val resumed = requireNotNull(repo.decidePause(paused, true))
        assertTrue(repo.decidePause(paused, true) == null)
        assertTrue(repo.decidePause(paused, false) == null)
        val actions = repo.messages(start.conversationId).first().filter { it.kind == "action_response" }
        assertEquals("继续本轮", actions.single().content)
        assertTrue(repo.context(start.conversationId).none { it.kind == "action_response" || it.kind == "execution_result" })
        assertEquals("terminal", requireNotNull(repo.decidePause(resumed, false)).status)
    }

    @Test fun confirmRecordsUserMessageOnce() = runBlocking {
        val turn = waiting(book)
        val row = card(turn)
        val item = proposalOf(row)
        assertTrue(coordinator.confirm(row.conversationId, row.id, setOf(item.id), row.revision) is InteractionOutcome.Continue)

        assertTrue("交互回复不进入模型上下文",
            repo.context(turn.conversationId).none { it.kind == "interaction_response" })
        val replies = repo.messages(turn.conversationId).first().filter { it.kind == "interaction_response" }
        assertEquals(1, replies.size)
        assertEquals("确认记账", replies.single().content)
        assertNotNull(replies.single().replyToMessageId)
        assertEquals(3500L, ledger.observeTotals(0, Long.MAX_VALUE).first().expense)

        val settled = requireNotNull(interactions.find(row.conversationId, row.id))
        assertEquals("confirmed", settled.decisionStatus)
        assertEquals("succeeded", settled.executionStatus)

        // 同一张卡片再次确认：决定已被消费，不得重复写入。
        assertEquals(InteractionOutcome.AlreadyHandled, coordinator.confirm(row.conversationId, row.id, setOf(item.id), row.revision))
        assertEquals(3500L, ledger.observeTotals(0, Long.MAX_VALUE).first().expense)
        assertEquals(1, repo.messages(turn.conversationId).first().count { it.kind == "interaction_response" })
        assertEquals("terminal", loop().run(turn.conversationId, turn.id).status)
    }

    @Test fun cancelRecordsMessageWithoutWriting() = runBlocking {
        val turn = waiting(book)
        val row = card(turn)
        assertTrue(coordinator.cancel(row.conversationId, row.id, row.revision) is InteractionOutcome.Continue)
        assertEquals(0L, ledger.observeTotals(0, Long.MAX_VALUE).first().count)
        val replies = repo.messages(turn.conversationId).first().filter { it.kind == "interaction_response" }
        assertEquals("取消", replies.single().content)
        assertEquals("cancelled", requireNotNull(interactions.find(row.conversationId, row.id)).decisionStatus)
        assertEquals("terminal", loop().run(turn.conversationId, turn.id).status)
    }

    @Test fun staleRevisionIsRejected() = runBlocking {
        val turn = waiting(call)
        val row = card(turn)
        val item = proposalOf(row)
        proposals.revise(item, mapOf("title" to "复核明细"))
        assertEquals(2, requireNotNull(interactions.find(row.conversationId, row.id)).revision)
        assertTrue(coordinator.confirm(row.conversationId, row.id, setOf(item.id), row.revision) is InteractionOutcome.Failed)
        assertTrue(tasks.observeTasks().first().isEmpty())
        val fresh = requireNotNull(interactions.find(row.conversationId, row.id))
        assertTrue(coordinator.confirm(row.conversationId, row.id, setOf(item.id), fresh.revision) is InteractionOutcome.Continue)
        assertEquals("复核明细", tasks.observeTasks().first().single().title)
    }

    /** 问卡的回答没有工具结果兜底，必须以普通用户消息进入模型上下文，否则模型会反复追问。 */
    @Test fun choiceAnswerReachesModelContext() = runBlocking {
        ledger.addCategory("交通")
        val turn = repo.start("记一笔咖啡 35", "test", "https://example.invalid", "{}")
        val raw = """{"type":"ask_user","question":"记得哪一类？","options":[{"id":"a","label":"餐饮"},{"id":"b","label":"交通"}]}"""
        val id = interactions.addWidget(db, SessionMessage(
            conversationId = turn.conversationId, turnId = turn.id,
            seq = repo.lastSeq(turn.conversationId) + 1,
            role = "assistant", kind = "message", status = "complete", content = raw,
            createTime = 1, updateTime = 1,
        ))
        val card = id.single()
        assertTrue(coordinator.respond(card.conversationId, card.id, "餐饮") is InteractionOutcome.Answer)

        val context = repo.context(turn.conversationId)
        val answer = context.firstOrNull { it.role == "user" && it.content == "选择：餐饮" }
        assertNotNull("回答消息应进入模型上下文，实际：" +
            context.joinToString { it.role + "/" + it.kind + "/" + it.content }, answer)
        assertEquals("message", answer!!.kind)
        assertEquals("问卡回答不能伪造工具结果", 0, context.count { it.role == "tool" })
    }

    /** 模型给了不存在的类别时，只保留真实类别；不足两个选项就不出卡片，退回普通文字。 */
    @Test fun invalidCategoryOptionsAreDropped() = runBlocking {
        ledger.addCategory("其他")
        val turn = repo.start("记一笔", "test", "https://example.invalid", "{}")
        val raw = """{"type":"ask_user","question":"这笔支出记入哪个类别？","options":[{"id":"a","label":"餐饮"},{"id":"b","label":"咖啡饮品"},{"id":"c","label":"其他"}]}"""
        val id = interactions.addWidget(db, SessionMessage(
            conversationId = turn.conversationId, turnId = turn.id,
            seq = repo.lastSeq(turn.conversationId) + 1,
            role = "assistant", kind = "message", status = "complete", content = raw,
            createTime = 1, updateTime = 1,
        ))
        val card = id.single()
        val options = org.json.JSONObject(card.definition).getJSONArray("options")
        assertEquals(2, options.length())
        assertTrue((0 until options.length()).none { options.getJSONObject(it).optString("label") == "咖啡饮品" })

        // 只剩一个合法类别时不出卡片，正文与说明照常显示。
        val only = """{"type":"ask_user","question":"记入哪个类别？","options":[{"id":"a","label":"餐饮"},{"id":"b","label":"咖啡饮品"}]}"""
        val second = interactions.addWidget(db, SessionMessage(
            conversationId = turn.conversationId, turnId = turn.id,
            seq = repo.lastSeq(turn.conversationId) + 1,
            role = "assistant", kind = "message", status = "complete", content = only,
            createTime = 1, updateTime = 1,
        ))
        assertTrue(second.isEmpty())
    }

}
