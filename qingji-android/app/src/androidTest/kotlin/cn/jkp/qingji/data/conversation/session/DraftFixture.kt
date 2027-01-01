package cn.jkp.qingji.data.conversation.session

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.agent.agentTurnParams
import cn.jkp.qingji.agent.withTarget
import cn.jkp.qingji.agent.interaction.InteractionCoordinator
import cn.jkp.qingji.agent.loop.input
import cn.jkp.qingji.agent.loop.message
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.writeTools
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.TimeProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

abstract class DraftFixture {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val path = File(context.cacheDir, "draft-${UUID.randomUUID()}").apply { check(mkdirs()) }
    protected val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        .also { it.sessionDirectory = path }
    protected var now = 1798338000000L
    protected val clock = TimeProvider { now }
    protected val turns = TurnRepository(db, clock)
    protected val proposals = ProposalRepository(db, clock)
    protected val cards = InteractionRepository(db, clock)
    protected val tasks = TaskRepository(db, clock)
    protected val coordinator = InteractionCoordinator(db, clock, proposals)
    protected val params = agentTurnParams("fixture", 65536L, "full")
    private val tools = ToolRegistry(writeTools())
    private var counter = 0

    @After fun close() {
        db.close()
        check(path.deleteRecursively())
    }

    protected fun scenario(block: suspend () -> Unit) = runBlocking { block() }
    protected suspend fun load(label: String): String {
        val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
        val name = assets.list("history")!!.single { it.startsWith("$label-") }
        val bytes = assets.open("history/$name").use { it.readBytes() }
        val cid = name.substringAfter("-").removeSuffix(".jsonl")
        val file = db.sessions.files.file(cid)
        file.parentFile!!.mkdirs()
        file.writeBytes(bytes)
        turns.ready()
        db.sessions.store.trimCache()
        assertTrue(turns.messages(cid).first().any { it.role=="user" })
        org.junit.Assert.assertArrayEquals(bytes,file.readBytes())
        return cid
    }

    protected suspend fun start(text: String, cid: String? = null, config: String = params) =
        turns.start(text,"test","https://example.invalid",config,cid)
    protected fun call(title: String, id: Long? = null) = if (id == null)
        ToolCall("t${++counter}","propose_task",JSONObject().put("title",title).toString())
    else ToolCall("t${++counter}","propose_edit",JSONObject().put("kind","task").put("id",id).put("title",title).toString())

    protected suspend fun place(turn: SessionTurn, vararg actions: ToolCall): SessionInteraction {
        val input = actions.map { it.withTarget(db,clock) }
        val messages = listOf(Completion.Success("",input.toList(),"tool_calls").message()) + input.map { call ->
            val args = JSONObject(call.arguments)
            val version = args.remove("expectedVersion")
            val result = tools.prepare(call.copy(arguments=args.toString())).run()
            if (version!=null) result.getJSONObject("draft").put("expectedVersion",version)
            JSONObject().put("role","tool").put("tool_call_id",call.id).put("content",result.toString())
        }
        val waiting = requireNotNull(proposals.place(turn, input.map { it.input() }, messages))
        assertTrue(waiting.detachedDraft)
        return cards.byTurn(turn.conversationId, turn.id).single()
    }
    protected suspend fun newDraft(title: String, cid: String? = null, config: String = params) =
        place(start(title, cid, config), call(title))
    protected suspend fun current(card: SessionInteraction) = requireNotNull(cards.find(card.conversationId, card.id))
    protected suspend fun rows(card: SessionInteraction) = proposals.byBatch(card.conversationId, requireNotNull(card.batchId))
    protected suspend fun fields(card: SessionInteraction) = JSONObject(rows(card).single().payload).getJSONObject("after")
    protected suspend fun events(card: SessionInteraction) = turns.messages(card.conversationId).first()
    protected suspend fun saved() = tasks.observeTasks().first().map { it.title }
    protected suspend fun finish(card: SessionInteraction) {
        val turn = turns.turn(card.conversationId, requireNotNull(card.turnId))
        if (turn.status == "running") turns.checkpoint(turn, "terminal")
    }
    protected suspend fun patch(card: SessionInteraction, changes: Map<String,String>, source: Long,
        owner: SessionTurn, origins: Map<String,String> = emptyMap()): SessionInteraction {
        val args = JSONObject().put("interactionId",card.id).put("revision",card.revision)
            .put("proposalId",rows(card).single().id)
        val fields = JSONObject()
        val facts = JSONObject()
        for ((key,value) in changes) {
            if (value.isNotEmpty()) fields.put(key,if (key.endsWith("Reminder")) value.toBooleanStrict() else value)
            facts.put(key,JSONObject().put("source",origins[key] ?: "model").put("messageId",source))
        }
        if (fields.length()>0) args.put("set",fields)
        if (changes.containsValue("")) args.put("clear",org.json.JSONArray(changes.filterValues { it.isEmpty() }.keys))
        args.put("fieldOrigins",facts)
        val action = ToolCall("patch${++counter}","update_proposal",args.toString())
        proposals.changeProposal(owner,action.input(),args,Completion.Success("",listOf(action),"tool_calls").message())
        return current(card)
    }

    protected suspend fun rejected(block: suspend () -> Unit) {
        val result = runCatching { block() }.exceptionOrNull()
        assertTrue("Expected draft guard, received $result", result is IllegalArgumentException || result is IllegalStateException)
    }
}
