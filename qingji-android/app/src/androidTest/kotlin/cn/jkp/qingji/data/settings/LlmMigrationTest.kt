package cn.jkp.qingji.data.settings

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.MIGRATION_6_7
import cn.jkp.qingji.data.database.QingjiDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LlmMigrationTest {
    @Test fun upgradesExportedV6AndEnforcesLlmUniqueKeys() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-llm-migration-${UUID.randomUUID()}.db"
        createLegacyV6(context, name) { legacy ->
            legacy.execSQL("INSERT INTO task (id, title, is_deleted, delete_time, create_time, update_time) VALUES (51, '保留待办', 0, NULL, 100, 100)")
        }
        val db = Room.databaseBuilder(context, QingjiDatabase::class.java, name)
            .addMigrations(MIGRATION_6_7, cn.jkp.qingji.data.database.MIGRATION_7_8, cn.jkp.qingji.data.database.MIGRATION_8_9, cn.jkp.qingji.data.database.MIGRATION_9_10, cn.jkp.qingji.data.database.MIGRATION_10_11, cn.jkp.qingji.data.database.MIGRATION_11_12, cn.jkp.qingji.data.database.MIGRATION_12_13, cn.jkp.qingji.data.database.MIGRATION_13_14, cn.jkp.qingji.data.database.MIGRATION_14_15, cn.jkp.qingji.data.database.MIGRATION_15_16, cn.jkp.qingji.data.database.MIGRATION_16_17, cn.jkp.qingji.data.database.MIGRATION_17_18).build()
        try {
            // 打开即由 Room 校验迁移后的两张新表、列、默认值与索引。
            val sql = db.openHelper.writableDatabase
            sql.query("SELECT start_reminder,due_reminder FROM task WHERE id=51").use {
                it.moveToFirst()
                assertEquals(0,it.getInt(0))
                assertEquals(0,it.getInt(1))
            }
            assertEquals("保留待办", sql.query("SELECT title FROM task WHERE id = 51").use {
                it.moveToFirst(); it.getString(0)
            })

            sql.execSQL(
                "INSERT INTO llm_provider (provider_key, display_name, base_url, api_protocol, create_time, update_time) " +
                    "VALUES ('deepseek', 'DeepSeek', 'https://api.deepseek.com', 'openai-chat', 1000, 1000)",
            )
            sql.query("SELECT is_builtin, last_test_time, last_test_result FROM llm_provider").use {
                it.moveToFirst()
                // 新建厂商默认不是内置，也没有测试记录。
                assertEquals(0, it.getInt(0))
                assertEquals(true, it.isNull(1))
                assertEquals(true, it.isNull(2))
            }
            // provider_key 是凭据与历史的引用键，不允许重复。
            expectConstraint {
                sql.execSQL(
                    "INSERT INTO llm_provider (provider_key, display_name, base_url, api_protocol, create_time, update_time) " +
                        "VALUES ('deepseek', '另一个', 'https://example.test', 'openai-chat', 1000, 1000)",
                )
            }

            sql.execSQL("INSERT INTO llm_model (provider_id, model_key, create_time, update_time) VALUES (1, 'deepseek-flash', 1000, 1000)")
            assertEquals(ToolSupport.UNKNOWN, sql.query("SELECT tool_support FROM llm_model").use {
                it.moveToFirst(); it.getString(0)
            })
            assertNull(sql.query("SELECT display_name FROM llm_model").use {
                it.moveToFirst()
                if (it.isNull(0)) null else it.getString(0)
            })
            // 同一厂商内模型名唯一，重复添加由数据库拒绝。
            expectConstraint {
                sql.execSQL("INSERT INTO llm_model (provider_id, model_key, create_time, update_time) VALUES (1, 'deepseek-flash', 1000, 1000)")
            }
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private inline fun expectConstraint(block: () -> Unit) {
        try {
            block()
            fail("constraint violation accepted")
        } catch (_: SQLiteConstraintException) {
        }
    }

    private fun createLegacyV6(context: Context, name: String, seed: (SQLiteDatabase) -> Unit) {
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val database = InstrumentationRegistry.getInstrumentation().context.assets
            .open("cn.jkp.qingji.data.database.QingjiDatabase/6.json")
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
            legacy.version = 6
        }
    }
}
