package cn.jkp.qingji.agent.tools

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.loop.Model
import cn.jkp.qingji.agent.loop.TurnLoop
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.interaction.proposalSummary
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 类别与想法标签的增删改查工具：提案、确认档位、撤销、名称冲突与引用计数。 */
@RunWith(AndroidJUnit4::class)
class LabelToolsTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
    private val turns = TurnRepository(db)
    private val proposals = ProposalRepository(db)
    private val ledger = LedgerRepository(db)
    private val ideas = IdeaRepository(db)
    private val tasks = TaskRepository(db)
    private val tools = ToolRegistry(
        readTools(tasks, ledger, SearchRepository(db), ideas = ideas) + writeTools(),
    )
    private var now = 1_000L

    @After fun close() = db.close()

    @Before fun seed() {
        runBlocking {
            ledger.addCategory("餐饮")
            ledger.addCategory("交通")
            ideas.addTag("生活")
        }
    }

    private fun loop(model: Model, repo: ProposalRepository = proposals) = TurnLoop(turns, tools, model, repo)

    private suspend fun run(calls: List<ToolCall>, repo: ProposalRepository = proposals, input: String = "测试") =
        loop(Model { turn, _, _ ->
            if (turn.roundCount == 0) Completion.Success("", calls, "tool_calls")
            else Completion.Success("完成", emptyList(), "stop")
        }, repo).let { loop ->
            val turn = turns.start(input, "test", "https://example.invalid", "{}")
            loop.run(turn.conversationId, turn.id)
        }

    private suspend fun pending(call: ToolCall): SessionProposal {
        val turn = run(listOf(call))
        assertEquals("waiting_user", turn.status)
        return proposals.cards(turn.conversationId, turn.id).first().single()
    }

    private fun call(action: String, kind: String, name: String, newName: String? = null, explicit: Boolean = false) = ToolCall(
        "1", "propose_label", JSONObject().put("kind", kind).put("action", action).put("name", name)
            .apply { if (newName != null) put("newName", newName) }
            .apply { if (explicit) put("explicit", true) }.toString(),
    )

    @Test fun queryLabelsReportsHiddenAndUsage() = runBlocking {
        val category = ledger.observeCategories().first().first { it.name == "餐饮" }.id
        ledger.save(null, LedgerInput("expense", false, "12", category, "午饭", 10L))
        val result = tools.prepare(ToolCall("q", "query_labels", "{}")).run()
        val categories = result.getJSONArray("categories")
        val food = (0 until categories.length()).map { categories.getJSONObject(it) }.single { it.getString("name") == "餐饮" }
        assertEquals(false, food.getBoolean("hidden"))
        assertEquals(1, food.getInt("usage"))
        assertEquals(1, result.getJSONArray("tags").length())
        // 指定 kind 只返回对应一类。
        val tags = tools.prepare(ToolCall("q", "query_labels", """{"kind":"tag"}""")).run()
        assertFalse(tags.has("categories"))
        assertEquals("生活", tags.getJSONArray("tags").getJSONObject(0).getString("name"))
    }

    @Test fun categoryCreateRenameDeleteWithConfirmAndUndo() = runBlocking {
        // 新增：未标 explicit 时进确认卡，确认后落库，5 秒内撤销软删。
        val create = pending(call("create", "category", "数码"))
        assertTrue(proposalSummary(create.payload, create.tool, create.targetType).contains("新增类别"))
        proposals.resolve(create.conversationId, create.batchId!!, setOf(create.id))
        val created = ledger.observeCategories().first().single { it.name == "数码" }
        proposals.undo(create.conversationId, create.batchId)
        assertTrue(ledger.observeCategories().first().single { it.name == "数码" }.isDeleted)
        // 重新添加同名恢复原类别（同一 id）。
        assertEquals(created.id, ledger.addCategory("数码"))

        // 改名：历史引用计数写进摘要；确认后原地改名，撤销改回。
        val food = ledger.observeCategories().first().first { it.name == "餐饮" }
        ledger.save(null, LedgerInput("expense", false, "20", food.id, "晚饭", 10L))
        val rename = pending(call("rename", "category", "餐饮", "餐饮美食"))
        val renameSummary = proposalSummary(rename.payload, rename.tool, rename.targetType)
        assertTrue(renameSummary.contains("修改类别"))
        assertTrue(renameSummary.contains("餐饮 → 餐饮美食"))
        assertTrue(renameSummary.contains("历史 1 笔账目同步显示新名称"))
        proposals.resolve(rename.conversationId, rename.batchId!!, setOf(rename.id))
        assertEquals("餐饮美食", ledger.observeCategories().first().first { it.id == food.id }.name)
        // 账目按 id 关联，历史账目展示跟随新名称。
        assertEquals("餐饮美食", ledger.observeCategories().first().single { it.id == food.id }.name)
        proposals.undo(rename.conversationId, rename.batchId)
        assertEquals("餐饮", ledger.observeCategories().first().first { it.id == food.id }.name)

        // 删除：确认卡说明历史保留与恢复方式；确认后软删，撤销恢复。
        val delete = pending(call("delete", "category", "餐饮"))
        val deleteSummary = proposalSummary(delete.payload, delete.tool, delete.targetType)
        assertTrue(deleteSummary.contains("删除类别"))
        assertTrue(deleteSummary.contains("历史 1 笔账目保留该类别"))
        assertTrue(deleteSummary.contains("重新添加同名可恢复"))
        proposals.resolve(delete.conversationId, delete.batchId!!, setOf(delete.id))
        assertTrue(ledger.observeCategories().first().first { it.id == food.id }.isDeleted)
        proposals.undo(delete.conversationId, delete.batchId)
        assertFalse(ledger.observeCategories().first().first { it.id == food.id }.isDeleted)
    }

    @Test fun tagCrudThroughSameTool() = runBlocking {
        val create = pending(call("create", "tag", "工作"))
        proposals.resolve(create.conversationId, create.batchId!!, setOf(create.id))
        val tag = ideas.observeTags().first().single { it.name == "工作" }
        val rename = pending(call("rename", "tag", "工作", "工作学习"))
        proposals.resolve(rename.conversationId, rename.batchId!!, setOf(rename.id))
        assertEquals("工作学习", ideas.observeTags().first().single { it.id == tag.id }.name)
        val delete = pending(call("delete", "tag", "工作学习"))
        proposals.resolve(delete.conversationId, delete.batchId!!, setOf(delete.id))
        assertTrue(ideas.observeTags().first().single { it.id == tag.id }.isDeleted)
        proposals.undo(delete.conversationId, delete.batchId)
        assertFalse(ideas.observeTags().first().single { it.id == tag.id }.isDeleted)
    }

    @Test fun onlyExplicitCreateAutoExecutes() = runBlocking {
        val auto = ProposalRepository(db, TimeProvider { now }) { false }
        val create = run(listOf(call("create", "category", "数码", explicit = true)), auto, "新增账目类别数码")
        assertEquals("terminal", create.status)
        assertTrue(ledger.observeCategories().first().any { it.name == "数码" && !it.isDeleted })
        val done = auto.committed(create.conversationId).first().single()
        auto.undo(done.conversationId, done.batchId!!)
        assertTrue(ledger.observeCategories().first().single { it.name == "数码" }.isDeleted)

        // 改名与删除即使 explicit=true 也必须确认。
        assertEquals("waiting_user", run(listOf(call("rename", "category", "餐饮", "餐饮美食", explicit = true)), auto).status)
        assertEquals("waiting_user", run(listOf(call("delete", "category", "餐饮", explicit = true)), auto).status)
    }

    @Test fun invalidLabelArgumentsDoNotWrite() = runBlocking {
        // 新增同名有效类别被拒绝，不产生提案。
        val duplicate = run(listOf(call("create", "category", "餐饮")))
        assertEquals("terminal", duplicate.status)
        assertTrue(proposals.cards(duplicate.conversationId, duplicate.id).first().isEmpty())
        assertEquals(1, ledger.observeCategories().first().count { it.name == "餐饮" })

        // 改名为已存在的类别（有效或隐藏都算）被拒绝。
        val hidden = ledger.observeCategories().first().first { it.name == "交通" }
        ledger.deleteCategory(hidden.id)
        val conflict = run(listOf(call("rename", "category", "餐饮", "交通")))
        assertEquals("terminal", conflict.status)
        assertTrue(proposals.cards(conflict.conversationId, conflict.id).first().isEmpty())
        assertEquals("餐饮", ledger.observeCategories().first().first { it.name == "餐饮" }.name)

        // 工具参数校验：rename 未给 newName 直接判无效。
        val bad = tools.prepare(ToolCall("x", "propose_label", """{"kind":"category","action":"rename","name":"餐饮"}""")).run()
        assertTrue(bad.has("error"))
    }

    @Test fun labelManagementDoesNotTouchActivityFeed() = runBlocking {
        val auto = ProposalRepository(db, TimeProvider { now }) { false }
        val before = db.activityEvents().latest()
        run(listOf(call("create", "tag", "工作", explicit = true)), auto, "新增想法标签工作")
        run(listOf(call("create", "category", "数码", explicit = true)), auto, "新增账目类别数码")
        assertEquals(before, db.activityEvents().latest())
        assertEquals(0L, db.activityEvents().latest())
    }
}
