package cn.jkp.qingji.agent.interaction

import cn.jkp.qingji.data.conversation.context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.structured.DisplayBlock
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.LocalBlock
import cn.jkp.qingji.agent.tools.ToolRegistry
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
import cn.jkp.qingji.ui.chat.ChatBlock
import cn.jkp.qingji.ui.chat.LocalContent
import cn.jkp.qingji.ui.chat.structuredChatBlocks
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R6：结构化消息复用既有交互链。重开时本地组件还原为真实卡片，
 * 确认、取消、回答都只落一次，追问不产生授权。
 */
@RunWith(AndroidJUnit4::class)
class StructuredInteractionChainTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val repo = TurnRepository(db)
    private val proposals = ProposalRepository(db)
    private val ledger = LedgerRepository(db)
    private val tasks = TaskRepository(db)
    private val interactions = InteractionRepository(db)
    private val coordinator = InteractionCoordinator(db, proposals = proposals)
    private val task = ToolCall("2", "propose_task", """{"title":"复核账单"}""")
    private val book = ToolCall("1", "propose_entry", """{"type":"expense","amount":"35","category":"餐饮"}""")
    private val tools = ToolRegistry(writeTools())

    @Before fun seed() { runBlocking { ledger.addCategory("餐饮") } }
    @After fun close() = db.close()

    private fun loop(vararg calls: ToolCall) = TurnLoop(repo, tools, Model { turn, _, _ ->
        if (turn.roundCount == 0) Completion.Success("", calls.toList(), "tool_calls")
        else Completion.Success("ok", emptyList(), "stop")
    }, proposals)

    private suspend fun waiting(vararg calls: ToolCall): SessionTurn {
        val turn = repo.start("测试", "test", "https://example.invalid", "{}")
        assertEquals("waiting_user", loop(*calls).run(turn.conversationId, turn.id).status)
        return turn
    }

    private suspend fun card(turn: SessionTurn): SessionInteraction =
        interactions.pending(turn.conversationId).single()

    private suspend fun proposalOf(row: SessionInteraction) =
        proposals.byBatch(row.conversationId, requireNotNull(row.batchId)).single()

    @Test fun t11EditedProposalReopensAsSingleCardAndWritesOnce() = runBlocking {
        val turn = waiting(task)
        val row = card(turn)
        val item = proposalOf(row)
        proposals.revise(item, mapOf("title" to "复核明细"))
        assertTrue(coordinator.confirm(row.conversationId, row.id, setOf(item.id), row.revision) is InteractionOutcome.Failed)
        val fresh = requireNotNull(interactions.find(row.conversationId, row.id))
        assertEquals(2, fresh.revision)
        assertTrue(coordinator.confirm(row.conversationId, row.id, setOf(item.id), fresh.revision) is InteractionOutcome.Continue)
        assertEquals("复核明细", tasks.observeTasks().first().single().title)
        assertEquals(1, repo.messages(turn.conversationId).first().count { it.kind == "interaction_response" })

        // 再点一次不重复写入；重开时结构化展示只有一个已确认卡片。
        assertEquals(InteractionOutcome.AlreadyHandled, coordinator.confirm(row.conversationId, row.id, setOf(item.id), fresh.revision))
        assertEquals(1, tasks.observeTasks().first().size)
        assertEquals(1, repo.messages(turn.conversationId).first().count { it.kind == "interaction_response" })

        val settled = requireNotNull(interactions.find(row.conversationId, row.id))
        val blocks = structuredChatBlocks(
            DisplayMessage(listOf(DisplayBlock.Local(LocalBlock.Proposal("p_one")))),
            mapOf("p_one" to LocalContent.Interaction(settled, emptyList())),
        )
        assertEquals(1, blocks.size)
        val shown = blocks.single() as ChatBlock.Proposal
        assertEquals("confirmed", shown.interaction.decisionStatus)
        assertEquals(1, shown.items.size)
    }

    @Test fun t12PartialSelectionAndUndoMatchBusinessRows() = runBlocking {
        val second = ToolCall("3", "propose_entry", """{"type":"expense","amount":"12","category":"餐饮"}""")
        val turn = waiting(book, second)
        val row = card(turn)
        val items = proposals.byBatch(row.conversationId, requireNotNull(row.batchId))
        assertEquals(2, items.size)

        assertTrue(coordinator.confirm(row.conversationId, row.id, setOf(items.first().id), row.revision) is InteractionOutcome.Continue)
        assertEquals("只写入勾选的一条", 3500L, ledger.observeTotals(0, Long.MAX_VALUE).first().expense)
        assertEquals(1, ledger.observeEntries(0, Long.MAX_VALUE).first().size)

        coordinator.undo(row.conversationId, requireNotNull(row.batchId), items.first().id)
        assertEquals(0L, ledger.observeTotals(0, Long.MAX_VALUE).first().expense)
        val messages = repo.messages(turn.conversationId).first()
        assertTrue(messages.any { it.kind == "undo_note" && it.payload.orEmpty().contains("已撤销") })
        val undo=messages.single { it.role=="user" && it.content=="撤销刚才的操作" }
        assertEquals(row.id,undo.interactionId)
        assertEquals("确认添加 1 项",messages.single { it.kind=="interaction_response" }.content)
        assertTrue(undo.id < messages.single { it.kind=="undo_note" }.id)
        assertTrue(repo.context(turn.conversationId).none { it.id==undo.id })
        assertEquals(1, messages.count { it.kind == "interaction_response" })
    }

    @Test fun t13ChoiceAndInputAnswerOnlyOnce() = runBlocking {
        ledger.addCategory("交通")
        val turn = repo.start("记一笔", "test", "https://example.invalid", "{}")
        val choice = widget(turn, """{"type":"ask_user","question":"记入哪一类？","options":[{"id":"a","label":"餐饮"},{"id":"b","label":"交通"}]}""")
        assertTrue(coordinator.respond(choice.conversationId, choice.id, "交通") is InteractionOutcome.Answer)
        assertEquals("answered", requireNotNull(interactions.find(choice.conversationId, choice.id)).decisionStatus)
        assertEquals(InteractionOutcome.AlreadyHandled, coordinator.respond(choice.conversationId, choice.id, "食饮"))

        val input = widget(turn, """{"type":"ask_input","question":"多少元？","fields":[{"key":"amount","label":"金额","kind":"amount"}]}""")
        assertTrue(coordinator.respond(input.conversationId, input.id, "35") is InteractionOutcome.Answer)
        assertEquals(InteractionOutcome.AlreadyHandled, coordinator.respond(input.conversationId, input.id, "42"))
        val userTexts = repo.messages(turn.conversationId).first().filter { it.role == "user" }
            .mapNotNull { it.content }
        assertEquals("重复提交不产生第二条回答", 1, userTexts.count { it.startsWith("选择：") })
        assertEquals(1, userTexts.count { it.contains("35") })
        assertTrue(userTexts.any { it == "选择：交通" })
        assertTrue("回答必须挂在原消息上",
            repo.messages(turn.conversationId).first().filter { it.role == "user" && it.content != "记一笔" }
                .all { it.replyToMessageId != null })

        val blocks = structuredChatBlocks(
            DisplayMessage(
                listOf(
                    DisplayBlock.Local(LocalBlock.Choice("c_one")),
                    DisplayBlock.Local(LocalBlock.Form("f_one")),
                ),
            ),
            mapOf(
                "c_one" to LocalContent.Interaction(requireNotNull(interactions.find(choice.conversationId, choice.id)), emptyList()),
                "f_one" to LocalContent.Interaction(requireNotNull(interactions.find(input.conversationId, input.id)), emptyList()),
            ),
        )
        assertEquals(listOf(ChatBlock.Choice::class, ChatBlock.Input::class), blocks.map { it::class })
        assertTrue((blocks.first() as ChatBlock.Choice).interaction.decisionStatus == "answered")
        assertTrue((blocks.last() as ChatBlock.Input).interaction.decisionStatus == "answered")
    }

    /** 登记一条正文里的本地组件，返回对应交互。 */
    private suspend fun widget(turn: SessionTurn, raw: String): SessionInteraction {
        val id = interactions.addWidget(db, SessionMessage(
            conversationId = turn.conversationId, turnId = turn.id,
            seq = repo.lastSeq(turn.conversationId) + 1,
            role = "assistant", kind = "message", status = "complete", content = raw,
            createTime = 1, updateTime = 1,
        ))
        val row = id.single()
        assertNotNull(row.definition)
        return row
    }
}
