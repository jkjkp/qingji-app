package cn.jkp.qingji.data.conversation.session

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class SessionIndexTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun recoveryOnlyReadsEligibleRowsInActivityOrder() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        try {
            val dao = db.sessionIndex()
            val row = SessionIndexEntity("a", pendingTurn = 1)
            dao.put(row)
            dao.put(row.copy(id = "b", pendingOperation = "op"))
            dao.put(row.copy(id = "c", pendingOperation = "op", status = "damaged"))
            dao.put(row.copy(id = "d", lastActiveTime = 3))
            dao.put(row.copy(id = "e", pendingTurn = null))
            val index = SessionIndexReconciler(SessionFileStore(context.cacheDir), dao) { fail(it) }
            assertEquals("a", index.select("a", "e"))
            assertEquals("e", index.select("c", "e"))
            assertEquals("d", index.select("unknown", null))
            assertEquals(listOf("b"), dao.operations().map { it.id })
            assertEquals(listOf("d", "a"), dao.pendingTurns().map { it.id })
        } finally {
            db.close()
        }
    }

    @Test fun rebuildsMissingAndStaleRowsWithoutLosingExecutionKeys() = runBlocking {
        val root = File(context.cacheDir, UUID.randomUUID().toString())
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        try {
            val dao = db.sessionIndex()
            val files = SessionFileStore(root)
            val warnings = mutableListOf<String>()
            val index = SessionIndexReconciler(files, dao) { warnings.add(it) }
            val store = SessionStore(files, index::committed)
            val id = UUID.randomUUID().toString()
            store.create(1, id) { record(Rename("甲", 1)) }
            val previous = dao.all().single()
            val receipt = AgentExecution("key", id, "confirm", "hash", 9, null)
            dao.insertExecution(receipt)
            // 模拟文件已提交、索引未更新。
            SessionStore(files).write(id) { record(Rename("乙", 2)) }
            index.reconcile()
            val current = dao.all().single()
            assertEquals("乙", current.title)
            dao.put(previous.copy(fileSize = current.fileSize, committedOffset = current.committedOffset))
            index.reconcile()
            assertEquals(current, dao.all().single())
            store.exclusive { dao.clear(); index.reconcile() }
            assertEquals(current, dao.all().single())
            assertEquals(receipt, dao.execution("key"))
            store.write(id) {
                insert(SessionTurn(conversationId = id, status = "running", model = "m", endpoint = "e",
                    createTime = 1, updateTime = 1))
            }
            files.file(id).appendText("{")
            index.reconcile()
            val repaired = dao.all().single()
            assertEquals(1L, repaired.pendingTurn)
            assertEquals(repaired.fileSize - 1, repaired.committedOffset)
            val text = files.file(id).readText().replace("甲", "损")
            files.file(id).writeText(text)
            index.reconcile()
            assertEquals("damaged", dao.all().single().status)
            assertEquals(text, files.file(id).readText())
            assertTrue(files.file(id).delete())
            index.reconcile()
            assertTrue(dao.all().isEmpty())
            assertTrue(warnings.isNotEmpty())
            assertEquals(receipt, dao.execution("key"))
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
