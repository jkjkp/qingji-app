package cn.jkp.qingji.data.conversation.session

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.SessionRuntime
import org.junit.Assume.assumeTrue
import cn.jkp.qingji.data.conversation.SessionOperations
import cn.jkp.qingji.data.conversation.freezeBatch
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

class SessionExecutionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val args = InstrumentationRegistry.getArguments()
    private val id = args.getString("sessionCrashId")?.let(::sessionUuid) ?: UUID.randomUUID().toString()
    private val name = "session-execution-$id.db"
    private val parent = File(context.cacheDir, "execution-$id")
    private val root = File(parent, "sessions")
    private val files = SessionFileStore(root)
    private var now = 1000L
    private val clock = TimeProvider { now }
    private fun open() = Room.databaseBuilder(context, QingjiDatabase::class.java, name).build()
    private var db = open()
    private val turn = SessionTurn(1, id, "waiting_user", model = "m", endpoint = "e", createTime = 1, updateTime = 1)
    private fun operations() = SessionOperations(db, clock) { fail(it) }

    @After fun cleanup() {
        db.close()
        context.deleteDatabase(name)
        parent.deleteRecursively()
    }

    private suspend fun seed(invalidSecond: Boolean = false) {
        LedgerRepository(db, clock).addCategory("餐饮")
        SessionStore(files).create(1, id) {
            insert(turn)
            val batch = JSONArray().put(JSONObject().put("role", "assistant"))
                .put(JSONObject().put("role", "tool").put("tool_call_id", "1"))
            val after = JSONObject().put("amount", "100").put("category", "餐饮")
                .put("timestamp", now).put("type", "expense")
            val payload = JSONObject().put("index", 1).put("batch", batch).put("after", after)
            val row = SessionProposal(1, id, 1, "r1", "propose_entry", "entry", null,
                payload.toString(), "placed", "b", createTime = 1, updateTime = 1)
            insert(row)
            if (invalidSecond) {
                after.put("category", "不存在")
                insert(row.copy(requestId = "r2", payload = payload.toString()))
            }
            val message = insert(SessionMessage(conversationId = id, turnId = 1, seq = 0, role = "assistant",
                kind = "tool_call", status = "complete", createTime = 1, updateTime = 1))
            val response = JSONObject().put("action", "CONFIRM").put("selected", JSONArray(state.proposals.keys))
            insert(SessionInteraction(conversationId = id, turnId = 1, messageId = message, blockId = "p0",
                type = "proposal", blocking = true, decisionStatus = "confirmed", executionStatus = "queued",
                batchId = "b", definition = "{}", response = response.toString(), responseKey = "confirm",
                createdTime = 1, updatedTime = 1))
            freezeBatch("b", state.proposals.keys, now)
        }
    }

    private suspend fun interruptResult() {
        val offset = files.read(id).offset
        val broken = SessionFileStore(root, sync = {
            // 模拟业务提交后、会话结果写到一半时停机。
            it.setLength(offset + 3)
            throw IOException("模拟断电")
        })
        val failure = runCatching { SessionStore(broken).locked(id) { operations().finish(this) } }.exceptionOrNull()
        assertTrue(failure.toString(), failure is IOException)
        db.close()
        db = open()
        assertEquals(1, db.sessionIndex().receipts().size)
    }

    private suspend fun resume() {
        val store = SessionStore(files)
        repeat(2) { store.locked(id) { operations().finish(this) } }
        assertTrue(db.sessionIndex().receipts().isEmpty())
        assertNull(files.read(id).pending)
    }

    @Test fun ledgerCommitAndUndoSurviveFileFailureExactlyOnce() = runBlocking {
        seed()
        interruptResult()
        now += 1500
        resume()
        assertEquals(10000L, db.ledger().activeAmount())
        assertEquals(1, db.ledger().observeEntries(0, Long.MAX_VALUE).first().size)
        val state = files.read(id)
        assertEquals(1, state.messages.values.count { it.role == "tool" })
        assertEquals(1000L, state.proposals.getValue(1).resolvedTime)
        SessionStore(files).write(id) { freezeBatch("b", setOf(1L), now, undo = true) }
        interruptResult()
        now += 10000
        resume()
        assertEquals(0L, db.ledger().activeAmount())
        assertEquals("undone", files.read(id).proposals.getValue(1).status)
        assertEquals(1, files.read(id).messages.values.count { it.kind == "undo_note" })
    }

    @Test fun queueInsertionIsNotRepeated() = runBlocking {
        SessionStore(files).create(1, id) {
            insert(turn.copy(status = "running"))
            insert(SessionMessage(conversationId = id, turnId = 1, seq = 1, role = "user", kind = "message",
                content = "原文", status = "complete", createTime = 1, updateTime = 1))
            record(IntentEvent(UUID.randomUUID().toString(), "defer", 1,
                JSONObject().put("status", "pending").put("reason", "网络异常").toString(), now))
        }
        interruptResult()
        resume()
        val row = db.conversations().queue().first().single()
        assertEquals("原文", row.rawText)
        assertEquals(row.id, JSONObject(files.read(id).turns.getValue(1).params!!).getLong("capture"))
    }

    @Test fun rejectedBatchRollsBackAllBusinessRows() = runBlocking {
        seed(invalidSecond = true)
        val failure = runCatching { SessionStore(files).locked(id) { operations().finish(this) } }.exceptionOrNull()
        assertTrue(failure.toString(), failure is OperationRejected)
        assertEquals(0L, db.ledger().activeAmount())
        assertTrue(db.sessionIndex().receipts().isEmpty())
        assertNull(files.read(id).pending)
    }

    /** 只在独立模拟器显式运行。外部看到就绪标记后强停进程，再用相同 UUID 运行 verify。 */
    @Test fun restartAtCommitBoundaries() = runBlocking {
        assumeTrue(args.containsKey("sessionCrashId"))
        val phase = args.getString("sessionCrashPhase")
        fun stopHere(): Nothing {
            File(parent, "paused").durableReplace(requireNotNull(phase))
            Thread.sleep(30000)
            error("未收到测试进程终止信号")
        }
        if (phase == "verify") {
            val stopped = File(parent, "paused").readText()
            val expected = if (stopped == "intent") 0L else 10000L
            assertEquals(expected, db.ledger().activeAmount())
            assertEquals(if (expected == 0L) 0 else 1, db.sessionIndex().receipts().size)
            repeat(2) { SessionRuntime(db, parent, null).ready() }
            assertEquals(10000L, db.ledger().activeAmount())
            assertEquals(1, db.ledger().observeEntries(0, Long.MAX_VALUE).first().size)
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM activity_event WHERE source='ai'").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
            assertTrue(db.sessionIndex().receipts().isEmpty())
            val result = files.read(id)
            assertNull(result.pending)
            assertEquals(1, result.messages.values.count { it.role == "tool" })
            assertEquals(1, result.settled.size)
        } else {
            check(phase in setOf("intent", "room", "settled"))
            seed()
            if (phase == "intent") stopHere()
            val offset = files.read(id).offset
            val interrupt = SessionFileStore(root, sync = {
                if (phase == "room") it.setLength(offset + 3)
                it.fd.sync()
                stopHere()
            })
            SessionStore(interrupt).locked(id) { operations().finish(this) }
        }
    }

    @Test fun conflictingReceiptNeverExecutesOrDiscardsTheDecision() = runBlocking {
        seed()
        val pending = requireNotNull(files.read(id).pending)
        val mismatch = AgentExecution(pending.operationId, id, pending.kind, "different", now, "{}")
        db.sessionIndex().insertExecution(mismatch)
        val result = runCatching { SessionStore(files).locked(id) { operations().finish(this) } }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals(0L, db.ledger().activeAmount())
        assertEquals(mismatch, db.sessionIndex().receipts().single())
        assertEquals(pending, files.read(id).pending)
    }
}
