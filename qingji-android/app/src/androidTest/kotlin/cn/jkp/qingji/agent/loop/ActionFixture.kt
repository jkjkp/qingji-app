package cn.jkp.qingji.agent.loop

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.agent.agentTurnParams
import cn.jkp.qingji.agent.withTarget
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.readTools
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.TimeProvider
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** 固定模型只负责供给工具参数。业务校验、提案、授权、执行、撤销和重读均走生产路径。 */
abstract class ActionFixture {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sessionDir = File(context.cacheDir, "action-${UUID.randomUUID()}").apply { check(mkdirs()) }
    protected val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        .also { it.sessionDirectory = sessionDir }
    protected val zone = ZoneId.systemDefault()
    protected fun millis(local: String) = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
    protected var now = millis("2026-12-26T14:00")
    protected val clock = TimeProvider { now }
    protected val turns = TurnRepository(db, clock)
    protected var strict = true
    protected val writes = ProposalRepository(db, clock) { strict }
    protected val interactions = InteractionRepository(db, clock)
    protected val ledger = LedgerRepository(db, clock)
    protected val ideas = IdeaRepository(db, clock)
    protected val tasks = TaskRepository(db, clock)
    protected val tools = ToolRegistry(
        readTools(tasks, ledger, SearchRepository(db), clock, zone, ideas) + writeTools()
    )
    private var nextCall = 0

    @After fun close() {
        db.close()
        check(sessionDir.deleteRecursively())
    }

    protected fun scenario(block: suspend () -> Unit) = runBlocking { block() }

    protected fun call(name: String, vararg fields: Pair<String, Any>): ToolCall {
        val args = JSONObject()
        fields.forEach { (key, value) -> args.put(key, value) }
        return ToolCall("test-${++nextCall}", name, args.toString())
    }

    protected fun task(title: String, vararg fields: Pair<String, Any>) =
        call("propose_task", "title" to title, *fields)
    protected fun edit(id: Long, vararg fields: Pair<String, Any>, kind: String = "task") =
        call("propose_edit", "kind" to kind, "id" to id, *fields)
    protected fun delete(id: Long, kind: String = "task", explicit: Boolean = false) =
        call("propose_delete", "kind" to kind, "id" to id, "explicit" to explicit)
    protected fun label(kind: String, action: String, name: String, vararg fields: Pair<String, Any>) =
        call("propose_label", "kind" to kind, "action" to action, "name" to name, *fields)
    protected fun idea(content: String, vararg fields: Pair<String, Any>) =
        call("propose_idea", "content" to content, *fields)
    protected fun entry(amount: String, vararg fields: Pair<String, Any>, type: String = "expense") =
        call("propose_entry", "amount" to amount, "type" to type, "category" to "餐饮", *fields)

    protected suspend fun entries() = ledger.observeEntries(0L, Long.MAX_VALUE).first()
    protected suspend fun taskList() = tasks.observeTasks().first()
    protected suspend fun ideaList() = ideas.observeIdeas().first()
    protected suspend fun categories() = ledger.observeCategories().first()
    protected suspend fun tags() = ideas.observeTags().first()
    protected suspend fun snapshot() = listOf(taskList(), entries(), ideaList(), categories(), tags())
    protected suspend fun timed(
        title: String = "取拍子", date: String = "2026-12-27", start: String = "15:00", due: String = "19:00",
    ) = requireNotNull(tasks.saveRecord(null, TaskDetailsInput(
        title, "穿好再取", date, start, date, due, startReminder = true, dueReminder = true
    )))

    protected suspend fun request(text: String, vararg calls: ToolCall, approve: Boolean = false) =
        turns.start(text, "fixture", "https://example.invalid",
            agentTurnParams("fixture", 65536L, "full")).let { turn ->
            var replies = 0
            val input = turns.messages(turn.conversationId).first().single { it.role=="user" }
            val prepared = calls.map {
                val args = JSONObject(it.arguments)
                if (approve) {
                    val facts = JSONObject()
                    for (key in args.keys()) if (key !in setOf("explicit","kind","action"))
                        facts.put(key,JSONObject().put("source","user").put("messageId",input.id))
                    args.put("explicit",true).put("fieldOrigins",facts)
                }
                it.copy(arguments=args.toString()).withTarget(db,clock)
            }
            val queries = prepared.mapNotNull {
                val args = JSONObject(it.arguments)
                if (args.has("expectedVersion")) args.optString("kind","task") else null
            }.distinct().map { kind ->
                when(kind) {
                    "task" -> call("query_tasks")
                    "entry" -> call("query_ledger","scope" to "all")
                    "idea" -> call("query_ideas")
                    else -> call("query_labels","kind" to kind)
                }
            }
            val script = listOf(queries,prepared).filter { it.isNotEmpty() }
            val model = Model { _, _, _ ->
                if (++replies <= script.size) Completion.Success("", script[replies-1], "tool_calls")
                else if (approve) Completion.Success("""{"agree":true}""",emptyList(),"stop")
                else Completion.Success("处理结束", emptyList(), "stop")
            }
            val result = TurnLoop(turns, tools, model, writes, clock).run(turn.conversationId, turn.id)
            assertTrue("固定提案必须实际经过工具调用", replies > 0)
            assertEquals(text, turns.messages(result.conversationId).first().first { it.role == "user" }.content)
            result
        }

    protected suspend fun pending(text: String, vararg calls: ToolCall): List<SessionProposal> {
        val before = snapshot()
        val turn = request(text, *calls)
        assertEquals("确认前业务记录改变", before, snapshot())
        val rows = writes.ofTurn(turn.conversationId, turn.id)
        assertEquals(calls.map { it.name }, rows.map { it.tool })
        assertTrue(rows.all { it.status == "placed" })
        val batch = rows.map { requireNotNull(it.batchId) }.distinct().single()
        assertEquals(batch, interactions.pending(turn.conversationId).single().batchId)
        return rows
    }

    protected suspend fun commit(text: String, call: ToolCall): SessionProposal {
        val row = pending(text, call).single()
        return choose(listOf(row)).single()
    }

    protected suspend fun choose(
        rows: List<SessionProposal>, selected: Set<Long> = rows.map { it.id }.toSet(),
    ): List<SessionProposal> {
        val first = rows.first()
        val batch = requireNotNull(first.batchId)
        val cid = first.conversationId
        writes.resolve(cid, batch, selected)
        db.sessions.store.trimCache()
        val saved = writes.byBatch(cid, batch)
        assertEquals(rows.map { it.id }, saved.map { it.id })
        saved.forEach {
            assertEquals(if (it.id in selected) "done" else "cancelled", it.status)
            if (it.id in selected) assertTrue(requireNotNull(it.targetId) > 0)
        }
        assertEquals(1, turns.messages(cid).first().count { it.role == "user" && it.actionKey != null })
        return saved
    }

    protected suspend fun cancel(text: String, call: ToolCall) {
        val before = snapshot()
        choose(pending(text, call), emptySet())
        assertEquals(before, snapshot())
    }

    protected suspend fun reject(text: String, call: ToolCall) {
        val before = snapshot()
        val turn = request(text, call)
        assertTrue(writes.ofTurn(turn.conversationId, turn.id).isEmpty())
        assertEquals(before, snapshot())
    }

    protected suspend fun undo(row: SessionProposal, only: Long? = null) {
        val batch = requireNotNull(row.batchId)
        writes.undo(row.conversationId, batch, only)
        db.sessions.store.trimCache()
        assertEquals("undone", writes.byBatch(row.conversationId, batch).single { it.id == row.id }.status)
    }

    protected suspend fun read(call: ToolCall): JSONObject {
        val before = snapshot()
        val result = tools.prepare(call).run()
        assertEquals(before, snapshot())
        return result
    }

    protected suspend fun matches(call: ToolCall, vararg ids: Long): JSONObject {
        val result = read(call)
        assertEquals("complete", result.getString("coverage"))
        assertEquals(ids.size, result.getInt("count"))
        for (key in listOf("items", "refs")) {
            val rows = result.getJSONArray(key)
            assertEquals(ids.sorted(), (0 until rows.length()).map { rows.getJSONObject(it).getLong("id") }.sorted())
        }
        return result
    }
}
