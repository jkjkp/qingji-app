package cn.jkp.qingji.data.activity

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.*
import cn.jkp.qingji.data.idea.IdeaInput
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import cn.jkp.qingji.domain.activity.ActivityKind

@RunWith(AndroidJUnit4::class)
class ActivityEventTest {
    private val zone = ZoneId.systemDefault()
    private val noon = LocalDate.of(2026, 12, 11).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val day = LocalDate.of(2026, 12, 11)

    private fun memoryDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), QingjiDatabase::class.java,
    ).build()

    @Test fun tasksCountCreateEditDeleteButNotCompleteOrUndo() = runBlocking {
        val db = memoryDb()
        try {
            val repo = TaskRepository(db, TimeProvider { noon })
            val id = repo.create("读书", "")
            repo.rename(id, "读书二")
            repo.editText(id, "读书三", "备注")
            repo.save(id, TaskDetailsInput("读书四", "", "", "", "", ""))
            repo.setCompleted(id, true)
            repo.delete(id)
            assertEquals(5, heat(db, ActivityKind.ALL)[day])
            repo.restore(id)
            assertEquals(4, heat(db, ActivityKind.ALL)[day])
            repo.delete(id)
            repo.restore(id)
            repo.rename(9999, "无此记录")
            assertEquals(4, heat(db, ActivityKind.ALL)[day])
        } finally { db.close() }
    }

    @Test fun ledgerAndIdeaCountAndScopeFilters() = runBlocking {
        val db = memoryDb()
        try {
            val time = TimeProvider { noon }
            val ledger = LedgerRepository(db, time)
            val cat = ledger.addCategory("餐饮")
            val entry = ledger.save(null, LedgerInput("expense", false, "12.50", cat, "", noon))
            ledger.save(entry, LedgerInput("expense", false, "13.00", cat, "", noon))
            val deleted = ledger.delete(entry)
            val ideas = IdeaRepository(db, time)
            val idea = ideas.save(null, IdeaInput("想法", noon, emptySet(), emptyList()))
            ideas.delete(idea).let { ideas.restore(it) }
            ledger.addCategory("新类别")   // 类别增删不计入
            assertEquals(3, heat(db, listOf(ActivityKind.LEDGER))[day])
            assertEquals(1, heat(db, listOf(ActivityKind.IDEA))[day])
            assertEquals(null, heat(db, listOf(ActivityKind.TASK))[day])
            assertEquals(4, heat(db, ActivityKind.ALL)[day])
            ledger.restore(deleted)
            assertEquals(2, heat(db, listOf(ActivityKind.LEDGER))[day])
        } finally { db.close() }
    }

    @Test fun snapshotsKeepOriginalAmountsTitlesAndTagsAcrossEditsAndDeletion() = runBlocking {
        val db = memoryDb()
        try {
            val time = TimeProvider { noon }
            val repo = ActivityRepository(db, time)
            val tasks = TaskRepository(db, time)
            val id = tasks.create("原始标题", "")
            tasks.rename(id, "新标题")
            tasks.save(id, TaskDetailsInput("新标题", "", "", "", "2026-12-18", "15:00"))
            val ledger = LedgerRepository(db, time)
            val cat = ledger.addCategory("餐饮")
            val input = LedgerInput("expense", false, "25", cat, "午餐", noon)
            val entry = ledger.save(null, input)
            ledger.save(entry, input.copy(amount = "28", title = "工作餐"))
            ledger.renameCategory(cat, "外卖")
            val deleted = ledger.delete(entry)
            val ideas = IdeaRepository(db, time)
            val idea = ideas.save(null, IdeaInput("甲".repeat(95) + "🌱延伸", noon, emptySet(), listOf("阅读")))
            ideas.save(idea, IdeaInput("改后", noon, emptySet(), listOf("灵感")))
            val all = repo.observeDay(day, ActivityKind.ALL).first()
            assertEquals(DayCounts(8, 3, 3, 2), all.counts)
            assertEquals(heat(db, ActivityKind.ALL)[day], all.counts.total)
            val items = all.items
            assertEquals(listOf("灵感"), items[0].content?.labels)
            assertTrue(items[0].content!!.changes.containsAll(listOf("新增标签 灵感", "移除标签 阅读")))
            assertEquals("甲".repeat(95) + "🌱…", items[1].content?.title)
            assertEquals(listOf("阅读"), items[1].content?.labels)
            assertEquals(listOf("外卖"), items[2].content?.labels)
            assertTrue(items.subList(2, 5).none { it.canOpen })
            assertEquals(listOf("金额  ¥25.00 → ¥28.00", "标题  无 → 工作餐"), items[3].content?.changes)
            assertEquals("工作餐", items[3].content?.title)
            assertEquals("午餐", items[3].content?.detail)
            assertEquals(-2500L, items[4].content?.amountFen)
            assertEquals(listOf("餐饮"), items[4].content?.labels)
            assertEquals(listOf("截止  无 → 2026-12-18 15:00"), items[5].content?.changes)
            assertEquals(listOf("标题  原始标题 → 新标题"), items[6].content?.changes)
            assertEquals("原始标题", items[7].content?.title)
            ledger.restore(deleted)
            val filtered = repo.observeDay(day, listOf(ActivityKind.LEDGER)).first()
            assertEquals(DayCounts(2, 0, 2, 0), filtered.counts)
            assertTrue(filtered.items.all { it.canOpen })
            assertTrue(repo.observeDay(day.plusDays(1), ActivityKind.ALL).first().items.isEmpty())
        } finally { db.close() }
    }

    @Test fun failedWriteRollsBackTheEvent() = runBlocking {
        val db = memoryDb()
        try {
            val repo = IdeaRepository(db, TimeProvider { noon })
            val failure = runCatching { repo.save(null, IdeaInput("", noon, emptySet(), emptyList())) }
            assertTrue(failure.isFailure)
            assertEquals(emptyMap<LocalDate, Int>(), heat(db, ActivityKind.ALL))
        } finally { db.close() }
    }

    @Test fun eventsOutsideTwelveMonthsAreIgnored() = runBlocking {
        val db = memoryDb()
        try {
            val dao = db.activityEvents()
            dao.insert(ActivityEventEntity(kind = "idea", action = "create", entityId = 1, localDate = "2025-12-11", occurredTime = 1))
            dao.insert(ActivityEventEntity(kind = "idea", action = "create", entityId = 2, localDate = "2025-12-12", occurredTime = 2))
            assertEquals(mapOf(LocalDate.of(2025, 12, 12) to 1), heat(db, ActivityKind.ALL))
        } finally { db.close() }
    }

    @Test fun migrationBackfillsCreateAndDeleteEvents() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-activity-migration-${UUID.randomUUID()}.db"
        val created = day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val deletedAt = day.plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val path = context.getDatabasePath(name).also { it.parentFile!!.mkdirs() }
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("cn.jkp.qingji.data.database.QingjiDatabase/4.json")
            .bufferedReader().use { JSONObject(it.readText()) }.getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val table = e.getString("tableName")
                legacy.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = e.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    legacy.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            legacy.execSQL("INSERT INTO task (id, title, is_deleted, delete_time, create_time, update_time) VALUES (1, '甲', 1, $deletedAt, $created, $deletedAt)")
            legacy.execSQL("INSERT INTO idea (id, content, occurred_time, is_deleted, create_time, update_time) VALUES (1, '乙', $created, 0, $created, $created)")
            legacy.version = 4
        }
        val db = Room.databaseBuilder(context, QingjiDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, cn.jkp.qingji.data.database.MIGRATION_7_8, cn.jkp.qingji.data.database.MIGRATION_8_9, cn.jkp.qingji.data.database.MIGRATION_9_10, cn.jkp.qingji.data.database.MIGRATION_10_11, cn.jkp.qingji.data.database.MIGRATION_11_12, cn.jkp.qingji.data.database.MIGRATION_12_13, cn.jkp.qingji.data.database.MIGRATION_13_14, cn.jkp.qingji.data.database.MIGRATION_14_15, cn.jkp.qingji.data.database.MIGRATION_15_16, cn.jkp.qingji.data.database.MIGRATION_16_17, cn.jkp.qingji.data.database.MIGRATION_17_18).build()
        try {
            val all = db.activityEvents().observeDaily("2000-01-01", ActivityKind.ALL).first().associate { it.day to it.count }
            assertEquals(mapOf(day.toString() to 2, day.plusDays(1).toString() to 1), all)
            val rows = ActivityRepository(db).observeDay(day, ActivityKind.ALL).first().items
            assertTrue(rows.all { it.event.snapshot == null && it.content?.changes?.isEmpty() == true })
            assertEquals("乙", rows.single { it.canOpen }.content?.title)
            assertEquals("甲", rows.single { !it.canOpen }.content?.title)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private suspend fun heat(db: QingjiDatabase, kinds: List<String>): Map<LocalDate, Int> =
        ActivityRepository(db, TimeProvider { noon }).observeHeat(kinds).first()
}
