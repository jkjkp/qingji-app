package cn.jkp.qingji.data.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class IndexMigrationTest {
    @Test fun upgradesV10ToV15KeepingDataAndUsingNewIndexes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-index-migration-${UUID.randomUUID()}.db"
        createV10(context, name) { legacy ->
            legacy.execSQL("INSERT INTO ledger_entry(entry_type,amount_fen,category_id,note,occurred_time,create_time,update_time) " +
                "VALUES ('expense',12800,1,'晚饭 在店里',1,1,1)")
            legacy.execSQL("INSERT INTO task (title,create_time,update_time,due_reminder) VALUES ('旧任务',1,1,1)")
            legacy.execSQL(
                "INSERT INTO activity_event (id, kind, action, entity_id, local_date, occurred_time, source) " +
                    "VALUES (1, 'task', 'delete', 9, '2026-12-15', 1000, 'user')",
            )
            legacy.execSQL("INSERT INTO agent_conversation VALUES (1, '会话', 1000, 1000, 1000)")
            legacy.execSQL(
                "INSERT INTO agent_message (id, conversation_id, seq, role, kind, status, content, create_time, update_time) " +
                    "VALUES (1, 1, 1, 'user', 'message', 'complete', '保留消息', 1000, 1000)",
            )
        }
        val db = Room.databaseBuilder(context, QingjiDatabase::class.java, name)
            .addMigrations(MIGRATION_10_11, cn.jkp.qingji.data.database.MIGRATION_11_12, cn.jkp.qingji.data.database.MIGRATION_12_13, cn.jkp.qingji.data.database.MIGRATION_13_14, cn.jkp.qingji.data.database.MIGRATION_14_15, cn.jkp.qingji.data.database.MIGRATION_15_16, MIGRATION_16_17, cn.jkp.qingji.data.database.MIGRATION_17_18).build()
        try {
            // 打开即由 Room 校验 v16 表、列、默认值与索引与实体定义一致。
            val sql = db.openHelper.writableDatabase
            assertEquals("保留消息", sql.query("SELECT content FROM agent_message WHERE id = 1").use {
                it.moveToFirst(); it.getString(0)
            })
            assertEquals(1, sql.query("SELECT COUNT(*) FROM activity_event").use {
                it.moveToFirst(); it.getInt(0)
            })
            for (index in listOf("idx_activity_entity_action", "idx_agent_message_conv_role_seq")) {
                assertEquals(1, sql.query(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = ?", arrayOf(index),
                ).use { it.moveToFirst(); it.getInt(0) })
            }

            // 重复执行索引与快照迁移不丢失原有记录。
            MIGRATION_10_11.migrate(sql)
            MIGRATION_11_12.migrate(sql)
            MIGRATION_12_13.migrate(sql)
            MIGRATION_13_14.migrate(sql)
            MIGRATION_14_15.migrate(sql)
            MIGRATION_15_16.migrate(sql)
            MIGRATION_16_17.migrate(sql)
            MIGRATION_17_18.migrate(sql)
            assertEquals(null, db.ledger().find(1)?.fxSnapshot)
            val entry = requireNotNull(db.ledger().find(1))
            assertEquals(null, entry.title)
            assertEquals("晚饭 在店里", entry.note)
            assertEquals(12800L, entry.amountFen)
            val old = requireNotNull(db.tasks().findById(1))
            assertEquals("旧任务", old.title)
            assertEquals(null, old.reminderPlan)
            assertTrue(old.typeId == null && !old.tentative && old.dueReminder)
            assertTrue(sql.query("SELECT snapshot FROM activity_event").use { it.moveToFirst() && it.isNull(0) })

            val removePlan = plan(sql,
                "DELETE FROM activity_event WHERE id = (SELECT MAX(id) FROM activity_event " +
                    "WHERE kind = 'task' AND entity_id = 9 AND action = 'delete')")
            assertTrue(removePlan.toString(), removePlan.any { it.contains("COVERING INDEX idx_activity_entity_action") })
            val previewPlan = plan(sql,
                "SELECT m.content FROM agent_message m WHERE m.conversation_id = 1 AND m.role = 'user' " +
                    "ORDER BY m.seq DESC LIMIT 1")
            assertTrue(previewPlan.toString(), previewPlan.any { it.contains("INDEX idx_agent_message_conv_role_seq") })

            // 迁移后撤销删除仍能命中并删除最近一条删除事件。
            assertEquals(1, db.activityEvents().removeLatestDelete("task", 9))
            assertEquals(0, sql.query("SELECT COUNT(*) FROM activity_event").use { it.moveToFirst(); it.getInt(0) })

            // 新唯一索引与旧唯一约束都仍需生效，且普通写入正常。
            sql.execSQL("INSERT INTO agent_message (conversation_id, seq, role, kind, status, content, create_time, update_time) VALUES (1, 2, 'assistant', 'message', 'complete', '回复', 1001, 1001)")
            assertEquals("回复", sql.query("SELECT content FROM agent_message WHERE id = 2").use {
                it.moveToFirst(); it.getString(0)
            })
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun plan(db: androidx.sqlite.db.SupportSQLiteDatabase, sql: String): List<String> =
        db.query("EXPLAIN QUERY PLAN $sql").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val detail = cursor.getColumnIndex("detail")
                    add(if (detail >= 0) cursor.getString(detail) else "")
                }
            }
        }

    private fun createV10(context: Context, name: String, seed: (SQLiteDatabase) -> Unit) {
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val database = InstrumentationRegistry.getInstrumentation().context.assets
            .open("cn.jkp.qingji.data.database.QingjiDatabase/10.json")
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
            legacy.version = 10
        }
    }
}
