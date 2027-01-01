package cn.jkp.qingji.data.conversation

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.MIGRATION_5_6
import cn.jkp.qingji.data.database.MIGRATION_6_7
import cn.jkp.qingji.data.database.QingjiDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AgentMigrationTest {
    @Test fun upgradesExportedV5AndEnforcesAgentUniqueKeys() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-agent-migration-${UUID.randomUUID()}.db"
        createLegacyV5(context, name) { legacy ->
            legacy.execSQL("INSERT INTO task (id, title, is_deleted, delete_time, create_time, update_time) VALUES (41, '保留待办', 0, NULL, 100, 100)")
        }
        val db = Room.databaseBuilder(context, QingjiDatabase::class.java, name)
            .addMigrations(MIGRATION_5_6, MIGRATION_6_7, cn.jkp.qingji.data.database.MIGRATION_7_8, cn.jkp.qingji.data.database.MIGRATION_8_9, cn.jkp.qingji.data.database.MIGRATION_9_10, cn.jkp.qingji.data.database.MIGRATION_10_11, cn.jkp.qingji.data.database.MIGRATION_11_12, cn.jkp.qingji.data.database.MIGRATION_12_13, cn.jkp.qingji.data.database.MIGRATION_13_14, cn.jkp.qingji.data.database.MIGRATION_14_15, cn.jkp.qingji.data.database.MIGRATION_15_16, cn.jkp.qingji.data.database.MIGRATION_16_17, cn.jkp.qingji.data.database.MIGRATION_17_18).build()
        try {
            // 打开即由 Room 校验迁移后的表、列、默认值与索引。
            val sql = db.openHelper.writableDatabase
            assertEquals("保留待办", sql.query("SELECT title FROM task WHERE id = 41").use {
                it.moveToFirst(); it.getString(0)
            })

            sql.execSQL("INSERT INTO agent_conversation VALUES (1, '会话', 1000, 1000, 1000)")
            sql.execSQL("INSERT INTO agent_message (conversation_id, seq, role, kind, status, content, create_time, update_time) VALUES (1, 1, 'user', 'message', 'complete', '你好', 1000, 1000)")
            assertEquals(0, sql.query("SELECT is_compacted FROM agent_message WHERE seq = 1").use {
                it.moveToFirst(); it.getInt(0)
            })
            // seq 在同一会话内唯一：并发分配读到同一个 MAX(seq) 时由此拒绝重复插入。
            expectConstraint {
                sql.execSQL("INSERT INTO agent_message (conversation_id, seq, role, kind, status, create_time, update_time) VALUES (1, 1, 'assistant', 'message', 'complete', 1000, 1000)")
            }

            sql.execSQL("INSERT INTO agent_proposal (conversation_id, request_id, tool, payload, status, create_time, update_time) VALUES (1, 'req-1', 'propose_task', '{}', 'queued', 1000, 1000)")
            // request_id 是该会话内的幂等键：重放同一请求不得产生第二条提案。
            expectConstraint {
                sql.execSQL("INSERT INTO agent_proposal (conversation_id, request_id, tool, payload, status, create_time, update_time) VALUES (1, 'req-1', 'propose_task', '{}', 'queued', 1000, 1000)")
            }

            sql.execSQL("INSERT INTO agent_turn (conversation_id, status, model, endpoint, create_time, update_time) VALUES (1, 'pending', 'gpt-x', 'https://example.test/v1', 1000, 1000)")
            assertEquals(0, sql.query("SELECT abort_requested, round_count, token_input, token_output FROM agent_turn WHERE status = 'pending'").use {
                it.moveToFirst(); it.getInt(0) + it.getInt(1) + it.getInt(2) + it.getInt(3)
            })

            sql.execSQL("INSERT INTO capture_queue (raw_text, source, status, create_time, update_time) VALUES ('记一笔午饭 20', 'chat', 'pending', 1000, 1000)")
            assertEquals(1, sql.query("SELECT COUNT(*) FROM capture_queue WHERE status = 'pending'").use {
                it.moveToFirst(); it.getInt(0)
            })

            // v10：旧消息补上交互关联列并可空，交互表按 (message_id, block_id) 与 response_key 防重。
            assertEquals(0, sql.query("SELECT COUNT(*) FROM agent_message WHERE reply_to_message_id IS NOT NULL").use {
                it.moveToFirst(); it.getInt(0)
            })
            sql.execSQL("""INSERT INTO agent_interaction (conversation_id, turn_id, message_id, block_id, type, blocking,
                decision_status, execution_status, revision, batch_id, definition, response_key, created_time, updated_time)
                VALUES (1, NULL, 1, 'p0', 'proposal', 1, 'pending', 'none', 1, 'batch-1', '{}', 'key-1', 1000, 1000)""")
            expectConstraint {
                sql.execSQL("""INSERT INTO agent_interaction (conversation_id, turn_id, message_id, block_id, type, blocking,
                    decision_status, execution_status, revision, batch_id, definition, response_key, created_time, updated_time)
                    VALUES (1, NULL, 1, 'p0', 'proposal', 1, 'pending', 'none', 1, 'batch-2', '{}', 'key-2', 1000, 1000)""")
            }
            expectConstraint {
                sql.execSQL("""INSERT INTO agent_interaction (conversation_id, turn_id, message_id, block_id, type, blocking,
                    decision_status, execution_status, revision, batch_id, definition, response_key, created_time, updated_time)
                    VALUES (1, NULL, 1, 'p1', 'proposal', 1, 'pending', 'none', 1, 'batch-1', '{}', 'key-1', 1000, 1000)""")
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

    private fun createLegacyV5(context: Context, name: String, seed: (SQLiteDatabase) -> Unit) {
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val database = InstrumentationRegistry.getInstrumentation().context.assets
            .open("cn.jkp.qingji.data.database.QingjiDatabase/5.json")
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
            legacy.version = 5
        }
    }
}
