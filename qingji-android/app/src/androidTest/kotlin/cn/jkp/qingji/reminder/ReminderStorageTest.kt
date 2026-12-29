package cn.jkp.qingji.reminder

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.database.SessionBackup
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReminderStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val input = TaskDetailsInput("取拍子", "", "2030-09-22", "15:00", "", "")
    private val plan = ReminderPlan(listOf(ReminderSpec("fixed", at = "2030-09-22T18:00"),
        ReminderSpec("start", -30, strength = "important")), 30, 2)

    @Test fun partialSchedulePostponePreservesFixedTimeAndUndoRestoresOriginalKeys() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        try {
            val repo = TaskRepository(db)
            val id = checkNotNull(repo.saveRecord(null, input.copy(reminderPlan = plan.encode())))
            suspend fun current() = requireNotNull(repo.findActive(id)).alerts(LocalTime.NOON, ZoneOffset.UTC)
            val original = current()
            assertEquals(2, original.size)
            assertEquals(listOf(plan.encode()), repo.recentReminderPlans())
            val snapshot = checkNotNull(repo.postponeTask(id, "2030-09-23"))
            assertEquals(original.last().key, current().first().key)
            assertEquals(original.first().time + 86400000L, current().last().time)
            assertTrue(repo.restorePostponed(listOf(snapshot)))
            assertEquals(original.map { it.key }, current().map { it.key })
            repo.setCompleted(id, true)
            assertTrue(current().isEmpty())
            repo.setCompleted(id, false)
            assertEquals(2, current().size)
            repo.delete(id)
            assertTrue(repo.recentReminderPlans().isEmpty())
        } finally { db.close() }
    }

    @Test fun backupsValidateBeforeApplyingAndOlderRowsRecoverOriginalSwitches() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val root = File(context.cacheDir, UUID.randomUUID().toString())
        db.sessionDirectory = root
        try {
            val repo = TaskRepository(db)
            val id = checkNotNull(repo.saveRecord(null, input.copy(reminderPlan = plan.encode())))
            val old = checkNotNull(repo.saveRecord(null, input.copy(title = "旧", startReminder = true)))
            val defaults = ReminderPlan(listOf(ReminderSpec("due", -45))).encode()
            var restored: String? = null
            val backup = SessionBackup(db, { JSONObject().put("reminderDefaults", defaults) },
                { restored = it.optString("reminderDefaults") })
            val out = ByteArrayOutputStream()
            backup.export(out)
            val raw = out.toString("UTF-8")
            val data = JSONObject(raw)
            val rows = data.getJSONObject("tables").getJSONArray("task")
            val header = rows.getJSONArray(0)
            val column = (0 until header.length()).single { header.getString(it) == "reminder_plan" }
            val filled = (1 until rows.length()).single { !rows.getJSONArray(it).isNull(column) }
            repo.rename(id, "本机")
            rows.getJSONArray(filled).put(column, "{bad")
            assertTrue(runCatching { backup.restore(data.toString().byteInputStream()) }.isFailure)
            assertEquals("本机", repo.findActive(id)?.title)
            assertNull(restored)
            backup.restore(raw.byteInputStream())
            assertEquals(defaults, restored)
            assertEquals(plan.encode(), repo.findActive(id)?.reminderPlan)
            assertEquals("取拍子", repo.findActive(id)?.title)
            assertEquals(true, repo.findActive(old)?.startReminder)
            for (i in 0 until rows.length()) rows.getJSONArray(i).remove(column)
            val ideas = data.getJSONObject("tables").getJSONArray("idea")
            val ideaHeader = ideas.getJSONArray(0)
            val ideaTitle = (0 until ideaHeader.length()).single { ideaHeader.getString(it) == "title" }
            for (i in 0 until ideas.length()) ideas.getJSONArray(i).remove(ideaTitle)
            data.put("schemaVersion", 2).put("settings", "{}")
            backup.restore(data.toString().byteInputStream())
            assertEquals("", restored)
            assertNull(repo.findActive(id)?.reminderPlan)
            assertEquals(ReminderPlan.legacy(true, false), repo.findActive(old)?.alertPlan())
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
