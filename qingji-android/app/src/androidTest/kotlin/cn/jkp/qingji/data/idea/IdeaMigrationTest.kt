package cn.jkp.qingji.data.idea

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.LEDGER_CREATE_CALLBACK
import cn.jkp.qingji.data.database.MIGRATION_1_2
import cn.jkp.qingji.data.database.MIGRATION_2_3
import cn.jkp.qingji.data.database.MIGRATION_3_4
import cn.jkp.qingji.data.database.MIGRATION_4_5
import cn.jkp.qingji.data.database.MIGRATION_5_6
import cn.jkp.qingji.data.database.MIGRATION_6_7
import cn.jkp.qingji.data.database.MIGRATION_16_17
import cn.jkp.qingji.data.database.QingjiDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class IdeaMigrationTest {
    @Test fun upgradesExportedV2AndKeepsTaskAndLedgerRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-idea-migration-${UUID.randomUUID()}.db"
        createLegacy(context, name, 2) { legacy ->
            legacy.execSQL("INSERT INTO task (id, title, note, completed_time, is_deleted, delete_time, create_time, update_time) VALUES (41, '保留待办', '原备注', 300, 0, NULL, 100, 300)")
            legacy.execSQL("INSERT INTO ledger_category (id, name, sort_order, is_deleted, delete_time, create_time, update_time) VALUES (7, '餐饮', 0, 0, NULL, 100, 100)")
            legacy.execSQL("INSERT INTO ledger_entry (id, entry_type, is_refund, amount_fen, category_id, note, occurred_time, is_deleted, delete_time, create_time, update_time) VALUES (11, 'expense', 0, 1234, 7, '午餐', 1000, 0, NULL, 100, 100)")
        }
        var db = open(context, name)
        try {
            assertEquals("保留待办", db.tasks().findById(41)?.title)
            assertEquals(1234L, db.ledger().find(11)?.amountFen)
            assertEquals("餐饮", db.ledgerCategories().find(7)?.name)
            val repo = IdeaRepository(db)
            val id = repo.save(null, IdeaInput("迁移后新增", 2000, emptySet(), listOf("生活")))
            db.close()
            db = open(context, name)
            val saved = IdeaRepository(db).observeIdeas().first().single()
            assertEquals(id, saved.idea.id)
            assertEquals("迁移后新增", saved.idea.content)
            assertEquals("生活", saved.tags.single().name)
            assertEquals("保留待办", db.tasks().findById(41)?.title)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun removesMoodFromExportedV3AndKeepsIdeaData() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-idea-mood-removal-${UUID.randomUUID()}.db"
        createLegacy(context, name, 3) { legacy ->
            legacy.execSQL("INSERT INTO idea (id, content, occurred_time, mood, is_deleted, delete_time, create_time, update_time) VALUES (9, '保留想法', 1500, 4, 0, NULL, 100, 1500)")
        }
        var db = open(context, name)
        try {
            val kept = db.ideas().find(9)
            assertEquals("保留想法", kept?.content)
            assertEquals(1500L, kept?.occurredTime)
            val newId = IdeaRepository(db).save(null, IdeaInput("新想法", 1600, emptySet(), emptyList()))
            assertTrue(newId > 9)
            assertEquals(2, IdeaRepository(db).observeCount().first())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun upgradesV16AddingOptionalTitleWithoutChangingIdeas() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-idea-title-migration-${UUID.randomUUID()}.db"
        createLegacy(context, name, 16) { legacy ->
            legacy.execSQL("INSERT INTO idea (id, content, occurred_time, is_deleted, delete_time, create_time, update_time) VALUES (5, '旧想法', 1500, 0, NULL, 100, 1500)")
        }
        var db = open(context, name)
        try {
            val old = requireNotNull(db.ideas().find(5))
            assertEquals("旧想法", old.content)
            assertEquals(null, old.title)
            val repo = IdeaRepository(db)
            val id = repo.save(null, IdeaInput("正文", 2000, emptySet(), emptyList(), "  标题  "))
            assertEquals("标题", requireNotNull(db.ideas().find(id)).title)
            repo.save(id, IdeaInput("正文", 2000, emptySet(), emptyList(), "   "))
            assertEquals(null, requireNotNull(db.ideas().find(id)).title)
            MIGRATION_16_17.migrate(db.openHelper.writableDatabase)
            db.close()
            db = open(context, name)
            assertEquals("旧想法", requireNotNull(db.ideas().find(5)).content)
            assertEquals(null, requireNotNull(db.ideas().find(5)).title)
            assertEquals("正文", requireNotNull(db.ideas().find(id)).content)
            assertEquals(null, requireNotNull(db.ideas().find(id)).title)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun open(context: Context, name: String): QingjiDatabase =
        Room.databaseBuilder(context, QingjiDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, cn.jkp.qingji.data.database.MIGRATION_7_8, cn.jkp.qingji.data.database.MIGRATION_8_9, cn.jkp.qingji.data.database.MIGRATION_9_10, cn.jkp.qingji.data.database.MIGRATION_10_11, cn.jkp.qingji.data.database.MIGRATION_11_12, cn.jkp.qingji.data.database.MIGRATION_12_13, cn.jkp.qingji.data.database.MIGRATION_13_14, cn.jkp.qingji.data.database.MIGRATION_14_15, cn.jkp.qingji.data.database.MIGRATION_15_16, MIGRATION_16_17, cn.jkp.qingji.data.database.MIGRATION_17_18)
            .addCallback(LEDGER_CREATE_CALLBACK).build()

    /** Builds a legacy database from the exported schema, then applies the seed rows. */
    private fun createLegacy(context: Context, name: String, schemaVersion: Int, seed: (SQLiteDatabase) -> Unit) {
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val database = InstrumentationRegistry.getInstrumentation().context.assets
            .open("cn.jkp.qingji.data.database.QingjiDatabase/$schemaVersion.json")
            .bufferedReader().use { JSONObject(it.readText()) }.getJSONObject("database")
        val entities = database.getJSONArray("entities")
        SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                legacy.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    legacy.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            seed(legacy)
            legacy.version = schemaVersion
        }
    }
}
