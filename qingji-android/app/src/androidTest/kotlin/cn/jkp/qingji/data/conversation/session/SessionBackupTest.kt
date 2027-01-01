package cn.jkp.qingji.data.conversation.session

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.database.SessionBackup
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

class SessionBackupTest {
    @Test fun singleJsonValidatesBeforeReplaceAndCanResumeAfterSwitch() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = File(ctx.cacheDir, UUID.randomUUID().toString())
        val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
        db.sessionDirectory = root
        try {
            val turns = TurnRepository(db)
            val first = turns.start("第一段🌱\n第二段", "m", "https://example.invalid", "{}")
            turns.defer(first, "网络不可用")
            val queue = turns.queue().first().single()
            val key = db.sessions.files.read(first.conversationId).settled.single()
            val receipt = requireNotNull(db.sessionIndex().execution(key))
            assertNull(receipt.receipt)
            val ledger = LedgerRepository(db)
            val category = ledger.addCategory("午饭")
            val fx = cn.jkp.qingji.domain.ledger.ForeignMoney("USD","15","actual",actual="100").json().toString()
            val id = ledger.save(null, LedgerInput("expense", false, "100", category, "店名", 1, "晚饭", fx))
            val ideaId = IdeaRepository(db).save(null, IdeaInput("旧想法正文", 1, emptySet(), emptyList(), "旧想法标题"))
            var scope = "想法"
            var interrupt = true
            val service = SessionBackup(db, {
                JSONObject().put("last", first.conversationId).put("scope", scope)
            }, {
                if (interrupt) throw IOException("模拟设置写入中断")
                scope = it.getString("scope")
            })
            val taskRepo = cn.jkp.qingji.data.task.TaskRepository(db)
            val rule = "L1:8:REGULAR:SKIP|2027-09-15|15|09:00||"
            taskRepo.save(null, cn.jkp.qingji.data.task.TaskDetailsInput("中秋", "", "", "", "", "",
                dueReminder = true, repeatRule = rule))
            val bytes = ByteArrayOutputStream()
            service.export(bytes)
            val json = bytes.toString("UTF-8")
            assertEquals(6, JSONObject(json).getInt("schemaVersion"))
            assertFalse(json.contains("session_index"))
            assertFalse(json.contains("llm_key_"))
            turns.clear()
            assertNull(db.sessionIndex().execution(key))
            assertTrue(turns.queue().first().isEmpty())
            ledger.addCategory("待替换")
            val second = turns.start("另一份", "m", "https://example.invalid", "{}")
            turns.checkpoint(second, "terminal")
            scope = "待办"
            for (bad in listOf(json.replace("第一段", "破坏"), json.dropLast(3),
                json.replace("\"schemaVersion\":6", "\"schemaVersion\":99"))) {
                assertTrue(runCatching { service.restore(bad.byteInputStream()) }.isFailure)
                assertEquals("另一份", turns.sessions().first().single().title)
                assertEquals("待办", scope)
            }
            val failure = runCatching { service.restore(json.byteInputStream()) }.exceptionOrNull()
            assertTrue(failure.toString(), failure is IOException)
            assertTrue(File(root, "restore.pending").exists())
            assertTrue(runCatching { turns.start("不能混写", "m", "e", "{}") }.isFailure)
            interrupt = false
            service.resume()
            service.resume()
            assertFalse(File(root, "restore.pending").exists())
            assertEquals("想法", scope)
            assertEquals(queue, turns.queue().first().single())
            assertEquals(receipt, db.sessionIndex().execution(key))
            assertEquals(first.conversationId, turns.sessions().first().single().id)
            assertEquals("第一段🌱\n第二段", turns.messages(first.conversationId).first().single().content)
            assertEquals(10000L, db.ledger().activeAmount())
            assertEquals("午饭", ledger.observeCategories().first().single().name)
            assertEquals("晚饭", ledger.findEntry(id)?.title)
            assertEquals("店名", ledger.findEntry(id)?.note)
            assertEquals(fx, ledger.findEntry(id)?.fxSnapshot)
            assertEquals("旧想法标题", db.ideas().find(ideaId)?.title)

            assertEquals(rule, taskRepo.observeTasks().first().single().repeatRule)
            val legacy = JSONObject(json).put("schemaVersion", 5)
            val taskTable = legacy.getJSONObject("tables").getJSONArray("task")
            taskTable.remove(1)
            service.restore(legacy.toString().byteInputStream())
            assertTrue(taskRepo.observeTasks().first().isEmpty())
            legacy.put("schemaVersion", 4)
            val entries = legacy.getJSONObject("tables").getJSONArray("ledger_entry")
            val keys = entries.getJSONArray(0)
            val fxColumn = (0 until keys.length()).single { keys.getString(it) == "fx_snapshot" }
            for (i in 0 until entries.length()) entries.getJSONArray(i).remove(fxColumn)
            service.restore(legacy.toString().byteInputStream())
            assertNull(ledger.findEntry(id)?.fxSnapshot)
            legacy.put("schemaVersion", 2)
            val tasks = legacy.getJSONObject("tables").getJSONArray("task")
            val columns = tasks.getJSONArray(0)
            val index = (0 until columns.length()).single { columns.getString(it) == "reminder_plan" }
            for (i in 0 until tasks.length()) tasks.getJSONArray(i).remove(index)
            val legacyIdeas = legacy.getJSONObject("tables").getJSONArray("idea")
            val ideaColumns = legacyIdeas.getJSONArray(0)
            val ideaTitle = (0 until ideaColumns.length()).single { ideaColumns.getString(it) == "title" }
            for (i in 0 until legacyIdeas.length()) legacyIdeas.getJSONArray(i).remove(ideaTitle)
            service.restore(legacy.toString().byteInputStream())
            assertEquals("晚饭", ledger.findEntry(id)?.title)
            assertNull(db.ideas().find(ideaId)?.title)
            assertEquals("旧想法正文", db.ideas().find(ideaId)?.content)
            legacy.put("schemaVersion", 1)
            val rows = legacy.getJSONObject("tables").getJSONArray("ledger_entry")
            val header = rows.getJSONArray(0)
            val titleIndex = (0 until header.length()).single { header.getString(it) == "title" }
            for (i in 0 until rows.length()) rows.getJSONArray(i).remove(titleIndex)
            service.restore(legacy.toString().byteInputStream())
            assertNull(ledger.findEntry(id)?.title)
            assertEquals("店名", ledger.findEntry(id)?.note)
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
