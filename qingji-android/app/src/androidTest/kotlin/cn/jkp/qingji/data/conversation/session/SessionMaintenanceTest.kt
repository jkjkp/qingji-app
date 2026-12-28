package cn.jkp.qingji.data.conversation.session

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.conversation.CaptureQueueEntity
import cn.jkp.qingji.data.conversation.SessionRuntime
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

class SessionMaintenanceTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val root = File(ctx.cacheDir, UUID.randomUUID().toString())
    private val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build().also { it.sessionDirectory = root }
    private val turns = TurnRepository(db)

    @After fun close() {
        db.close()
        root.deleteRecursively()
    }

    @Test fun equalLocalIdsAndInterruptedRemoval() = runBlocking {
        val first = turns.start("甲", "m", "e", "{}")
        val second = turns.start("乙", "m", "e", "{}")
        assertEquals(first.id, second.id)
        assertTrue(runCatching { turns.deleteSession(first.conversationId) }.isFailure)
        turns.defer(first, "离线")
        turns.checkpoint(second, "terminal")
        val other = db.conversations().enqueue(CaptureQueueEntity(rawText = "分享", source = "share",
            status = "pending", createTime = 1, updateTime = 1))
        val files = db.sessions.files
        val bytes = turns.bytes()
        val target = File(files.directory, "${first.conversationId}.deleting")
        assertTrue(files.file(first.conversationId).renameTo(target))
        assertEquals(bytes, turns.bytes())
        repeat(2) { SessionRuntime(db, root, null).ready() }
        assertFalse(target.exists())
        assertEquals(second.conversationId, db.sessionIndex().all().single().id)
        assertEquals("乙", turns.recent(second.conversationId, 1).first().single().content)
        assertEquals(other, db.conversations().queue().first().single().id)
        assertTrue(runCatching { turns.renameSession(first.conversationId, "已删除") }.isFailure)
        db.conversations().enqueue(CaptureQueueEntity(rawText = "聊天", source = "chat",
            status = "pending", createTime = 1, updateTime = 1))
        File(root, "sessions.clearing").durableReplace("clear")
        repeat(2) { SessionRuntime(db, root, null).ready() }
        assertEquals(other, db.conversations().queue().first().single().id)
        assertTrue(db.sessionIndex().all().isEmpty())
        assertEquals(0L, turns.bytes())
    }

    @Test fun recoveryMergesFailedIndexWritesBeforeFiltering() = runBlocking {
        val dao = db.sessionIndex()
        val failing = object : SessionIndexDao by dao {
            override suspend fun put(row: SessionIndexEntity) { throw IOException() }
        }
        val index = SessionIndexReconciler(db.sessions.files, failing) { }
        val id = UUID.randomUUID().toString()
        dao.put(SessionIndexEntity(id, pendingTurn = 1))
        val state = SessionState(id, 1)
        val operation = UUID.randomUUID().toString()
        state.applyEvent(IntentEvent(operation, "queue", null, "{}", 1))
        index.committed(state)
        assertEquals(id, index.operations().single().id)
        assertTrue(index.pendingTurns().isEmpty())
        state.applyEvent(Settled(operation, "done", 2))
        index.committed(state)
        assertTrue(index.operations().isEmpty())
        assertTrue(index.pendingTurns().isEmpty())
    }

    @Test fun failedIndexUpdateAndUnreadableDirectoryPreserveResults() = runBlocking {
        val dao = db.sessionIndex()
        val failing = object : SessionIndexDao by dao {
            override suspend fun put(row: SessionIndexEntity) { throw IOException() }
        }
        val files = db.sessions.files
        val errors = mutableListOf<String>()
        val index = SessionIndexReconciler(files, failing) { errors.add(it) }
        val id = UUID.randomUUID().toString()
        SessionStore(files, index::committed).create(1, id) { record(Rename("标题", 1)) }
        assertEquals(id, index.all().single().id)
        assertTrue(errors.isNotEmpty())
        assertTrue(dao.all().isEmpty())
        SessionIndexReconciler(files, dao) { fail(it) }.reconcile()
        val invalid = SessionFileStore(files.file(id))
        assertTrue(runCatching { SessionIndexReconciler(invalid, dao) { fail(it) }.reconcile() }.isFailure)
        assertEquals("标题", dao.all().single().title)
    }
}
