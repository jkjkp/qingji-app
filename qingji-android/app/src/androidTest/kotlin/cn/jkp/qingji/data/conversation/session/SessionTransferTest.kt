package cn.jkp.qingji.data.conversation.session

import android.content.Context
import android.os.Debug
import android.util.Log
import org.junit.Assume.assumeTrue
import kotlin.system.measureTimeMillis
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.room.withTransaction
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.SessionRuntime
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.database.MIGRATION_13_14
import cn.jkp.qingji.data.database.QingjiDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

class SessionTransferTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "transfer-${UUID.randomUUID()}.db"
    private val root = File(context.cacheDir, name)
    private val files = SessionFileStore(File(root, "sessions"))

    private fun legacy() {
        val asset = "cn.jkp.qingji.data.database.QingjiDatabase/13.json"
        val entities = InstrumentationRegistry.getInstrumentation().context.assets.open(asset)
            .bufferedReader().use { JSONObject(it.readText()) }.getJSONObject("database").getJSONArray("entities")
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                fun create(obj: JSONObject) = db.execSQL(obj.getString("createSql")
                    .replace("\${TABLE_NAME}", entity.getString("tableName")))
                create(entity)
                val indexes = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indexes.length()) create(indexes.getJSONObject(j))
            }
            db.execSQL("INSERT INTO agent_conversation VALUES (8,'迁移',4,1,5)")
            db.execSQL("INSERT INTO agent_turn (id,conversation_id,status,model,endpoint,params,create_time,update_time) VALUES (7,8,'waiting_user','m','e','{\"capture\":6}',1,2)")
            db.execSQL("INSERT INTO agent_message (id,conversation_id,turn_id,seq,role,kind,status,content,is_compacted,create_time,update_time) VALUES (9,8,7,1,'user','message','complete','原文',1,1,2)")
            db.execSQL("INSERT INTO agent_interaction (id,conversation_id,turn_id,message_id,block_id,type,blocking,decision_status,execution_status,revision,definition,created_time,updated_time) VALUES (11,8,7,9,'w0','choice',1,'pending','none',1,'{}',1,2)")
            db.execSQL("INSERT INTO agent_proposal (id,conversation_id,turn_id,request_id,tool,payload,status,create_time,update_time) VALUES (12,8,7,'r','propose_task','{}','done',1,2)")
            db.execSQL("INSERT INTO capture_queue VALUES (6,'原文','chat','pending',NULL,1,2)")
            db.execSQL("INSERT INTO task (title,create_time,update_time,due_reminder) VALUES ('业务',1,1,1)")
            db.version = 13
        }
    }

    private fun open() = Room.databaseBuilder(context, QingjiDatabase::class.java, name)
        .addMigrations(MIGRATION_13_14, cn.jkp.qingji.data.database.MIGRATION_14_15, cn.jkp.qingji.data.database.MIGRATION_15_16, cn.jkp.qingji.data.database.MIGRATION_16_17, cn.jkp.qingji.data.database.MIGRATION_17_18).build()

    private fun interrupted(failAt: Int) = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val settings = PreferenceDataStoreFactory.create(scope = scope) { File(root, "state.preferences_pb") }
        settings.edit { it[legacyChatKey] = 8L }
        val failing = object : DataStore<Preferences> by settings {
            var count = 0
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                if (++count == failAt) throw IOException("模拟中断")
                return settings.updateData(transform)
            }
        }
        try {
            legacy()
            val db = open()
            val id = try {
                assertEquals(8L, db.legacySessions().conversations().single().id)
                val error = runCatching { SessionTransfer(db, files, failing) { fail(it) }.run() }.exceptionOrNull()
                assertTrue(error.toString(), error is IOException)
                assertEquals(failAt == 2, db.legacySessions().conversations().isEmpty())
                assertNull(settings.data.first()[transferDone])
                db.sessionIndex().all().single().id
            } finally { db.close() }
            val restarted = open()
            try {
                repeat(2) { SessionTransfer(restarted, files, settings) { fail(it) }.run() }
                assertTrue(restarted.legacySessions().conversations().isEmpty())
                assertFalse(restarted.legacySessions().orphaned())
                assertEquals(id, settings.data.first()[lastSessionKey])
                assertEquals(true, settings.data.first()[transferDone])
                assertEquals(id, files.directory.listFiles()!!.single().nameWithoutExtension)
                val state = files.read(id)
                assertEquals("原文", state.messages.getValue(9).content)
                assertTrue(state.messages.getValue(9).isCompacted)
                assertEquals(7L, state.index().pendingTurn)
                assertEquals(9L, state.interactions.getValue(11).messageId)
                assertEquals("done", state.proposals.getValue(12).status)
                assertNull(state.pending)
                assertEquals(6L, restarted.conversations().queue().first().single().id)
                assertEquals("业务", restarted.tasks().findById(1)?.title)
            } finally { restarted.close() }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }

    @Test fun resumesBeforeLegacyCleanup() = interrupted(1)
    @Test fun resumesAfterLegacyCleanup() = interrupted(2)

    @Test fun insufficientSpaceKeepsSourceAndMapping() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val settings = PreferenceDataStoreFactory.create(scope = scope) { File(root, "state.preferences_pb") }
        try {
            legacy()
            val db = open()
            try {
                val result = runCatching { SessionTransfer(db, files, settings, { 0L }) { fail(it) }.run() }
                assertTrue(result.exceptionOrNull() is IOException)
                assertEquals(8L, db.legacySessions().conversations().single().id)
                val manifest = File(root, "session-transfer.json")
                val id = JSONObject(manifest.readText()).getJSONObject("ids").getString("8")
                assertFalse(files.file(id).exists())
                SessionTransfer(db, files, settings) { fail(it) }.run()
                assertEquals("原文", files.read(id).recent(1).single().content)
            } finally { db.close() }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }

    @Test fun measureLegacyTransfer() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("sessionScale") == "1")
        val count = args.getString("sessionCount")?.toInt() ?: 100
        require(count in setOf(100, 500, 1000))
        val messages = if (count == 100) 1000 else 10000
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val settings = PreferenceDataStoreFactory.create(scope = scope) { File(root, "scale.preferences_pb") }
        val path = context.getDatabasePath(name)
        try {
            legacy()
            SQLiteDatabase.openOrCreateDatabase(path, null).use { sql ->
                sql.beginTransaction()
                try {
                    for (i in 2..count) sql.execSQL("INSERT INTO agent_conversation VALUES (?,'容量',4,1,5)",
                        arrayOf(i + 10))
                    val insert = "INSERT INTO agent_message (conversation_id,seq,role,kind,status,content," +
                        "is_compacted,create_time,update_time) VALUES (?,?,'user','message','complete',?,0,1,2)"
                    val body = "会话记录".repeat(12)
                    for (i in 2..messages) sql.execSQL(insert, arrayOf<Any>(8, i, body))
                    for (i in 2..count) sql.execSQL(insert, arrayOf<Any>(i + 10, 1, body))
                    sql.setTransactionSuccessful()
                } finally { sql.endTransaction() }
            }
            val before = path.length()
            val db = open()
            try {
                val migration = SessionTransfer(db, files, settings) { fail(it) }
                val elapsed = measureTimeMillis { migration.run() }
                val restart = measureTimeMillis { migration.run() }
                val rows = db.sessionIndex().all()
                assertEquals(count, rows.size)
                val large = files.read(rows.single { it.title == "迁移" }.id)
                assertEquals(messages, large.messages.size)
                assertEquals("会话记录".repeat(12), large.recent(1).single().content)
                val total = rows.sumOf { it.fileSize }
                Log.i("QingjiScale", "transfer=$count large=$messages migrationMs=$elapsed restartMs=$restart " +
                    "sourceBytes=$before filesBytes=$total dbBytes=${path.length()} pssKiB=${Debug.getPss()}")
            } finally { db.close() }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }

    @Test fun shrinkFailureOnlyRetriesVacuum() = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val settings = PreferenceDataStoreFactory.create(scope = scope) { File(root, "shrink.preferences_pb") }
        val pending = booleanPreferencesKey("session_vacuum_pending")
        val warnings = mutableListOf<String>()
        try {
            legacy()
            val db = open()
            try {
                val migration = SessionTransfer(db, files, settings) { warnings.add(it) }
                migration.run()
                val row = db.sessionIndex().all().single()
                val hash = files.file(row.id).sha256()
                settings.edit { it[pending] = true }
                // SQLite 在事务内禁止 VACUUM，以此注入确定的缩库错误。
                db.withTransaction { migration.run() }
                assertEquals(true, settings.data.first()[pending])
                assertEquals(1, warnings.size)
                migration.run()
                assertNull(settings.data.first()[pending])
                assertEquals(true, settings.data.first()[transferDone])
                assertEquals(row, db.sessionIndex().all().single())
                assertEquals(hash, files.file(row.id).sha256())
            } finally { db.close() }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }

    @Test fun migratesConfirmedButUnexecutedSelectionExactlyOnce() = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val settings = PreferenceDataStoreFactory.create(scope = scope) { File(root, "queued.preferences_pb") }
        try {
            legacy()
            settings.edit { it[legacyChatKey] = 999L }
            SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { sql ->
                val response = """{"action":"CONFIRM","source":"button","selected":[12]}"""
                sql.execSQL("""UPDATE agent_interaction SET type='proposal',batch_id='group',
                    decision_status='confirmed',execution_status='queued',response_key='legacy',
                    response=?,answered_time=3 WHERE id=11""", arrayOf(response))
                val payload = """{"index":1,"batch":[{"role":"assistant"},{"role":"tool","tool_call_id":"1"}],
                    "after":{"amount":"100","category":"餐饮","timestamp":1000,"type":"expense"}}"""
                sql.execSQL("""UPDATE agent_proposal SET tool='propose_entry',target_type='entry',
                    batch_id='group',status='placed',payload=? WHERE id=12""", arrayOf(payload))
            }
            val db = open()
            try {
                LedgerRepository(db).addCategory("餐饮")
                SessionTransfer(db, files, settings) { fail(it) }.run()
                val row = db.sessionIndex().all().single()
                assertNull(settings.data.first()[lastSessionKey])
                val key = requireNotNull(row.pendingOperation)
                assertEquals(0L, db.ledger().activeAmount())
                repeat(2) { SessionRuntime(db, root, settings).ready() }
                assertEquals(10000L, db.ledger().activeAmount())
                assertEquals(1, db.ledger().observeEntries(0, Long.MAX_VALUE).first().size)
                assertTrue(db.conversations().queue().first().isEmpty())
                val saved = files.read(row.id)
                assertEquals("done", saved.proposals.getValue(12).status)
                assertEquals("legacy", saved.interactions.getValue(11).responseKey)
                assertTrue(key in saved.settled)
                assertNull(requireNotNull(db.sessionIndex().execution(key)).receipt)
            } finally { db.close() }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }
}
