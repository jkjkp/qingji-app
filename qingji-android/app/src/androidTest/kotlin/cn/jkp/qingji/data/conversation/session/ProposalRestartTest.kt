package cn.jkp.qingji.data.conversation.session

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.SessionOperations
import cn.jkp.qingji.data.conversation.SessionRuntime
import cn.jkp.qingji.data.conversation.ToolCallInput
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** 由 tools/agent/restart.py 对隔离应用强停。覆盖修订后只选一项的真实提案卡片。 */
class ProposalRestartTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = SystemTimeProvider
    private val phases = setOf("intent","room","settled")
    private val plan = ReminderPlan(listOf(ReminderSpec("fixed",at="2099-12-28T18:00")))

    @Test fun restartProposalAtCommitBoundaries() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("sessionCrashId"))
        check(context.packageName=="cn.jkp.qingji.agentqa")
        val key = sessionUuid(requireNotNull(args.getString("sessionCrashId")))
        val phase = requireNotNull(args.getString("sessionCrashPhase"))
        val name = "restart-proposal-$key.db"
        val parent = File(context.cacheDir,"execution-$key")
        val files = SessionFileStore(File(parent,"sessions"))
        val db = Room.databaseBuilder(context,QingjiDatabase::class.java,name).build()
            .also { it.sessionDirectory=parent }
        try {
            if (phase=="verify") {
                verify(db,parent,files)
            } else {
                require(phase in phases)
                val id = prepareAndFreeze(db)
                File(parent,"session").durableReplace(id)
                val snapshot = files.read(id)
                assertNotNull(snapshot.pending)
                assertEquals("confirm",snapshot.pending!!.kind)
                assertEquals(1,JSONObject(snapshot.pending!!.request).getJSONArray("selected").length())
                assertEquals(0,db.tasks().findActive().size)
                if (phase=="intent") pause(parent,phase)
                val boundary = SessionFileStore(files.directory,sync={
                    // Room 已提交。分别模拟会话尾部未完整落盘、已持久化但凭据尚未清理。
                    if (phase=="room") it.setLength(snapshot.offset+3)
                    it.fd.sync()
                    pause(parent,phase)
                })
                SessionStore(boundary).locked(id) { SessionOperations(db,clock) { fail(it) }.finish(this) }
                fail("进程没有到达要求的中断位置")
            }
        } finally {
            db.close()
            context.deleteDatabase(name)
            parent.deleteRecursively()
        }
    }

    private fun pause(parent: File, phase: String): Nothing {
        File(parent,"paused").durableReplace(phase)
        Thread.sleep(30000)
        error("未收到强停信号")
    }

    private suspend fun prepareAndFreeze(db: QingjiDatabase): String {
        val turns = TurnRepository(db,clock)
        val proposals = ProposalRepository(db,clock)
        val cards = InteractionRepository(db,clock)
        val turn = turns.start("添加拿拍子和买杯子","offline","https://example.invalid",
            JSONObject().put("draftProtocol",3).toString())
        val id = turn.conversationId
        val source = db.sessions.store.read(id) { it.messages.values.single { row -> row.role=="user" }.id }
        fun task(index: Int, title: String): ToolCallInput {
            val fact = JSONObject().put("source","user").put("messageId",source)
            val args = JSONObject().put("title",title).put("fieldOrigins",JSONObject().put("title",fact))
            return ToolCallInput("task-$index","propose_task",args.toString())
        }
        val calls = listOf(task(1,"拿拍子"),task(2,"买杯子"))
        val assistant = JSONObject().put("role","assistant").put("tool_calls",JSONArray(calls.map {
            JSONObject().put("id",it.id).put("type","function").put("function",
                JSONObject().put("name",it.name).put("arguments",it.arguments))
        }))
        val results = calls.map {
            JSONObject().put("role","tool").put("tool_call_id",it.id)
                .put("content",JSONObject().put("draft",JSONObject(it.arguments)).toString())
        }
        val waiting = requireNotNull(proposals.place(turn,calls,listOf(assistant)+results))
        assertTrue(waiting.detachedDraft)
        assertEquals(3,JSONObject(waiting.params!!).getInt("draftProtocol"))
        val card = cards.byTurn(id,turn.id).single()
        val chosen = proposals.byBatch(id,card.batchId!!).first()
        proposals.revise(card,chosen,mapOf("startDate" to "2099-12-28","startTime" to "15:00",
            "reminderPlan" to plan.encode(),"note" to "带收据"))
        val latest = requireNotNull(cards.find(id,card.id))
        assertEquals(card.revision+1,latest.revision)
        // 正常入口会同步开始第二个事务，测试在同一冻结函数返回后断开。
        db.sessions.store.write(id) {
            cards.decideIn(this,latest.id,InteractionAction.Confirm,setOf(chosen.id),latest.revision,null,"button")
        }
        return id
    }

    private suspend fun verify(db: QingjiDatabase, parent: File, files: SessionFileStore) {
        val id = sessionUuid(File(parent,"session").readText())
        val phase = File(parent,"paused").readText()
        require(phase in phases)
        val expected = if (phase=="intent") 0 else 1
        assertEquals(expected,db.tasks().findActive().size)
        assertEquals(expected,db.sessionIndex().receipts().size)
        val before = files.read(id)
        assertEquals(phase!="settled",before.pending!=null)
        assertEquals(if (phase=="settled") 1 else 0,before.messages.values.count { it.kind=="draft_receipt" })
        repeat(2) { SessionRuntime(db,parent,null).ready() }
        val task = db.tasks().findActive().single()
        assertEquals("拿拍子",task.title)
        assertEquals("带收据",task.note)
        assertEquals("15:00",task.startTime)
        assertNull(task.dueTime)
        assertFalse(task.startReminder || task.dueReminder)
        assertEquals(plan,ReminderPlan.decode(requireNotNull(task.reminderPlan)))
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM activity_event WHERE source='ai'").use {
            assertTrue(it.moveToFirst())
            assertEquals(1,it.getInt(0))
        }
        assertTrue(db.sessionIndex().receipts().isEmpty())
        val result = files.read(id)
        assertNull(result.pending)
        assertEquals(1,result.settled.size)
        assertEquals(2,result.messages.values.count { it.role=="user" })
        assertEquals(listOf("task-1","task-2"),result.messages.values.filter { it.role=="tool" }.map { it.toolCallId })
        assertEquals(1,result.messages.values.count { it.kind=="draft_receipt" })
        val card = result.interactions.values.single()
        assertEquals(DecisionStatus.Confirmed,card.decisionStatus)
        assertEquals(ExecutionStatus.PartiallySucceeded,card.executionStatus)
        assertEquals(before.interactions.values.single().revision,card.revision)
        assertEquals(before.interactions.values.single().responseKey,card.responseKey)
        assertEquals(listOf("done","cancelled"),result.proposals.values.map { it.status })
        val selected = result.proposals.values.first()
        assertEquals(task.id,selected.targetId)
        assertEquals(task.note,JSONObject(selected.payload).getJSONObject("saved").getString("note"))
    }
}
