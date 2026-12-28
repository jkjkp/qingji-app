package cn.jkp.qingji.data.database

import android.database.sqlite.SQLiteDatabase
import cn.jkp.qingji.domain.task.ReminderPlan
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.room.withTransaction
import cn.jkp.qingji.data.conversation.session.SessionFileStore
import cn.jkp.qingji.data.conversation.session.durableReplace
import cn.jkp.qingji.data.conversation.session.index
import cn.jkp.qingji.data.conversation.session.sessionUuid
import cn.jkp.qingji.data.conversation.session.syncDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 系统文件选择器只提供输入输出流。临时库和中断恢复标记均在应用私有目录。 */
class SessionBackup internal constructor(
    private val db: QingjiDatabase,
    private val readSettings: suspend () -> JSONObject,
    private val applySettings: suspend (JSONObject) -> Unit,
    private val status: (applying: Boolean, failed: Boolean) -> Unit = { _, _ -> },
) {
    private val runtime get() = db.sessions
    private val files get() = runtime.files
    private val root get() = files.directory.parentFile!!
    private val stage get() = File(root, "restore-stage")
    private val marker get() = File(root, "restore.pending")
    private val stagedFiles get() = SessionFileStore(File(stage, "sessions"))
    private val stagedDb get() = File(stage, "data.db")
    private val settings get() = File(stage, "settings.json")
    private val previous get() = File(stage, "previous")
    private val mutex = Mutex()

    private suspend fun requireIdle() {
        check(!marker.exists()) { "请先完成上次恢复" }
        check(db.sessionIndex().receipts().isEmpty()) { "存在未完成的业务操作" }
        for (row in db.sessionIndex().all()) {
            check(row.status == "ok" && row.pendingOperation == null) { "存在异常会话或未完成的业务操作" }
            if (row.pendingTurn != null) check(files.read(row.id).turns[row.pendingTurn]?.status != "running") {
                "请先结束正在处理的回合"
            }
        }
    }

    suspend fun export(output: OutputStream) = withContext(Dispatchers.IO) {
        runtime.ready()
        mutex.withLock {
            runtime.store.exclusive {
                requireIdle()
                val prefs = readSettings().toString()
                JsonWriter(output.bufferedWriter()).use { out ->
                    out.beginObject().name("schemaVersion").value(3L)
                    out.name("settings").value(prefs)
                    out.name("tables")
                    db.withTransaction { BackupTables.write(db.openHelper.readableDatabase, out) }
                    out.name("sessions").beginObject()
                    val entries = checkNotNull(files.directory.listFiles())
                    for (file in entries.filter { it.extension == "jsonl" }) {
                        val id = file.nameWithoutExtension
                        val state = files.read(id)
                        check(state.pending == null && state.turns.values.none { it.status == "running" })
                        out.name(id).beginArray()
                        var remaining = state.offset
                        file.bufferedReader().use { reader ->
                            while (remaining > 0) {
                                val line = requireNotNull(reader.readLine())
                                remaining -= line.toByteArray().size + 1
                                out.value(line)
                            }
                        }
                        check(remaining == 0L)
                        out.endArray()
                    }
                    out.endObject()
                    check(readSettings().toString() == prefs) { "设置已变化，请重新导出" }
                    out.endObject()
                }
            }
        }
    }

    suspend fun restore(input: InputStream) = withContext(Dispatchers.IO) {
        runtime.ready()
        mutex.withLock {
            check(!marker.exists())
            if (stage.exists()) check(stage.deleteRecursively())
            check(stagedFiles.directory.mkdirs())
            try {
                JsonReader(input.bufferedReader()).use { reader ->
                    reader.beginObject()
                    require(reader.nextName() == "schemaVersion")
                    val version = reader.nextInt()
                    require(version in 1..3)
                    require(reader.nextName() == "settings")
                    val prefs = JSONObject(reader.nextString())
                    settings.durableReplace(prefs.toString())
                    require(reader.nextName() == "tables")
                    BackupTables.read(db.openHelper.readableDatabase, reader, stagedDb, version)
                    require(reader.nextName() == "sessions")
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val id = sessionUuid(reader.nextName())
                        val file = stagedFiles.file(id)
                        check(file.createNewFile())
                        reader.beginArray()
                        FileOutputStream(file).use { stream ->
                            val writer = stream.bufferedWriter()
                            while (reader.hasNext()) {
                                val line = reader.nextString()
                                require('\n' !in line && '\r' !in line)
                                writer.write(line)
                                writer.write("\n")
                            }
                            writer.flush()
                            stream.fd.sync()
                        }
                        reader.endArray()
                        val state = stagedFiles.read(id)
                        require(state.offset == file.length() && state.pending == null)
                    }
                    reader.endObject()
                    reader.endObject()
                    require(reader.peek() == JsonToken.END_DOCUMENT)
                    validateReferences(prefs)
                    syncDirectory(stagedFiles.directory)
                    syncDirectory(stage)
                }
                runtime.store.exclusive {
                    requireIdle()
                    withContext(NonCancellable) {
                        try {
                            marker.durableReplace("verified")
                            runtime.store.maintenancePending = true
                            status(true, false)
                            applyStaged()
                            status(false, false)
                        } catch (e: Exception) {
                            runtime.store.maintenancePending = marker.exists()
                            status(false, marker.exists())
                            throw e
                        }
                    }
                }
            } finally {
                if (!marker.exists()) stage.deleteRecursively()
            }
        }
    }

    private fun validateReferences(prefs: JSONObject) {
        val ids = checkNotNull(stagedFiles.directory.listFiles()).map { it.nameWithoutExtension }.toSet()
        if (prefs.has("last")) require(prefs.getString("last") in ids)
        if (prefs.has("reminderDefaults")) {
            val plan = ReminderPlan.decode(prefs.getString("reminderDefaults"))
            require(plan.items.none { it.anchor == "fixed" })
            require(plan.items.isNotEmpty() || plan.intervalMinutes == 0)
        }
        if (prefs.has("time")) java.time.LocalTime.parse(prefs.getString("time"))
        if (prefs.has("theme")) require(prefs.getString("theme") in setOf("浅色", "深色", "跟随系统"))
        if (prefs.has("scope")) require(prefs.getString("scope") in setOf("全部", "待办", "账目", "想法"))
        for (key in listOf("confirm", "ai")) if (prefs.has(key)) prefs.getBoolean(key)
        openStage().use { source ->
            if (prefs.has("model")) source.rawQuery("SELECT id FROM llm_model WHERE id=?",
                arrayOf(prefs.getLong("model").toString())).use { require(it.moveToFirst()) }
            source.rawQuery("SELECT DISTINCT session_id FROM agent_execution", null).use {
                while (it.moveToNext()) require(it.getString(0) in ids)
            }
            for (id in ids) {
                val state = stagedFiles.read(id)
                require(state.turns.values.none { it.status == "running" })
                source.rawQuery("SELECT operation_id FROM agent_execution WHERE session_id=?", arrayOf(id)).use {
                    while (it.moveToNext()) require(it.getString(0) in state.settled)
                }
                for (turn in state.turns.values) {
                    val capture = turn.captureId
                    if (capture != null) source.rawQuery("SELECT id FROM capture_queue WHERE id=?",
                        arrayOf(capture.toString())).use { require(it.moveToFirst()) }
                }
            }
        }
    }

    private fun openStage() = SQLiteDatabase.openDatabase(stagedDb.path, null, SQLiteDatabase.OPEN_READONLY)

    /** 标记存在时只允许续做同一份已校验的覆盖恢复，不能开始第二次覆盖。 */
    suspend fun resume() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (marker.isFile) runtime.store.exclusive { applyStaged() }
        }
    }

    private suspend fun applyStaged() {
        val prefs = JSONObject(settings.readText())
        if (!previous.exists()) {
            Files.move(files.directory.toPath(), previous.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncDirectory(stage)
            syncDirectory(root)
        }
        if (stagedFiles.directory.exists()) {
            Files.move(stagedFiles.directory.toPath(), files.directory.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncDirectory(stage)
            syncDirectory(root)
        }
        val rows = checkNotNull(files.directory.listFiles()).map { files.read(it.nameWithoutExtension).index() }
        openStage().use { source ->
            db.withTransaction {
                BackupTables.restore(source, db.openHelper.writableDatabase)
                db.sessionIndex().clear()
                rows.forEach { db.sessionIndex().put(it) }
            }
        }
        applySettings(prefs)
        runtime.restored()
        Files.delete(marker.toPath())
        syncDirectory(root)
        stage.deleteRecursively()
    }
}
