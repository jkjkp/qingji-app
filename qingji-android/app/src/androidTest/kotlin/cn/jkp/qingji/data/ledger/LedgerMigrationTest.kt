package cn.jkp.qingji.data.ledger

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.data.database.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LedgerMigrationTest {
    @Test fun upgradesExportedV1WithoutChangingTasksOrReseedingOnReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-ledger-migration-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("cn.jkp.qingji.data.database.QingjiDatabase/1.json").bufferedReader().use { JSONObject(it.readText()) }
            .getJSONObject("database").getJSONArray("entities").getJSONObject(0)
        SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
            legacy.execSQL(schema.getString("createSql").replace("\${TABLE_NAME}", "task"))
            val indices = schema.getJSONArray("indices")
            for (i in 0 until indices.length()) legacy.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", "task"))
            legacy.execSQL("INSERT INTO task (id, title, note, completed_time, is_deleted, delete_time, create_time, update_time) VALUES (41, '保留待办', '原备注', 300, 0, NULL, 100, 300)")
            legacy.execSQL("INSERT INTO task (id, title, is_deleted, delete_time, create_time, update_time) VALUES (42, '已删除待办', 1, 400, 100, 400)")
            legacy.version = 1
        }
        fun open() = Room.databaseBuilder(context, QingjiDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, cn.jkp.qingji.data.database.MIGRATION_7_8, cn.jkp.qingji.data.database.MIGRATION_8_9, cn.jkp.qingji.data.database.MIGRATION_9_10, cn.jkp.qingji.data.database.MIGRATION_10_11, cn.jkp.qingji.data.database.MIGRATION_11_12, cn.jkp.qingji.data.database.MIGRATION_12_13, cn.jkp.qingji.data.database.MIGRATION_13_14, cn.jkp.qingji.data.database.MIGRATION_14_15, cn.jkp.qingji.data.database.MIGRATION_15_16, cn.jkp.qingji.data.database.MIGRATION_16_17, cn.jkp.qingji.data.database.MIGRATION_17_18).addCallback(LEDGER_CREATE_CALLBACK).build()
        var db = open()
        try {
            val repo = LedgerRepository(db)
            val categories = repo.observeCategories().first()
            assertEquals(7, categories.size) // opens Room and validates generated v2 schema
            assertEquals("保留待办", db.tasks().findById(41)?.title)
            assertEquals("原备注", db.tasks().findById(41)?.note)
            assertEquals(300L, db.tasks().findById(41)?.completedTime)
            assertEquals(400L, db.tasks().findById(42)?.deleteTime)
            repo.deleteCategory(categories.first().id)
            db.close()
            db = open()
            assertEquals(6, LedgerRepository(db).observeCategories().first().count { !it.isDeleted })
            assertEquals(7, LedgerRepository(db).observeCategories().first().size)
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
