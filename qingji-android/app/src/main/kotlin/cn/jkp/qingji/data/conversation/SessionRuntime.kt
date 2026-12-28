package cn.jkp.qingji.data.conversation

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.room.withTransaction
import cn.jkp.qingji.data.conversation.session.OperationRejected
import cn.jkp.qingji.data.conversation.session.SessionFileStore
import cn.jkp.qingji.data.conversation.session.SessionIndexReconciler
import cn.jkp.qingji.data.conversation.session.SessionReplay
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionStore
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTransfer
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.durableReplace
import cn.jkp.qingji.data.conversation.session.lastSessionKey
import cn.jkp.qingji.data.conversation.session.syncDirectory
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 一个数据库实例对应一个会话目录，所有仓库与后台恢复共用初始化结果和锁。 */
internal class SessionRuntime(
    private val db: QingjiDatabase,
    root: File,
    private val preferences: DataStore<Preferences>?,
) {
    val warning = MutableStateFlow<String?>(null)
    val files = SessionFileStore(File(root, "sessions"))
    private val restoring = File(root, "restore.pending")
    private val clearing = File(root, "sessions.clearing")
    private val index = SessionIndexReconciler(files, db.sessionIndex(), ::report)
    internal val store = SessionStore(files, index::committed)
    // 同库多个 TurnRepository 可能同时收到恢复请求。网络等待不能长持会话文件锁。
    private val executing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    internal suspend fun runOnce(cid: String, id: Long, execute: suspend () -> SessionTurn): SessionTurn {
        if (!executing.add(cid)) return read(cid) { it.turns.getValue(id) }
        return try { execute() } finally { executing.remove(cid) }
    }
    private val gate = Mutex()
    @Volatile private var initialized = false
    var invalidate: (String?) -> Unit = {}

    private fun report(text: String) { warning.value = text }

    fun restored() {
        store.maintenancePending = false
        index.reset()
        invalidate(null)
    }

    suspend fun ready() {
        if (initialized) {
            check(!store.maintenancePending) { "请先完成覆盖恢复" }
            return
        }
        withContext(Dispatchers.IO) {
            gate.withLock {
                check(!restoring.exists()) { "请先完成覆盖恢复" }
                if (initialized && !clearing.exists()) return@withLock
                try {
                    db.openHelper.writableDatabase
                    preferences?.let { SessionTransfer(db, files, it, report = ::report).run() }
                    if (files.directory.mkdirs()) syncDirectory(files.directory.parentFile!!)
                    if (clearing.exists()) store.exclusive { finishClear() }
                    store.maintenancePending = false
                    entries().filter { it.extension == "creating" }.forEach { Files.delete(it.toPath()) }
                    entries().filter { it.extension == "deleting" }.forEach { finishDelete(it) }
                    index.reconcile(preferences?.data?.first()?.get(lastSessionKey))
                    val receipts = db.sessionIndex().receipts().groupBy { it.sessionId }
                    // 只有存在待核对回执时才需要查找无 pendingOperation 的会话。
                    val rows = if (receipts.isEmpty()) index.operations() else index.all().filter { it.status == "ok" }
                    if (receipts.isNotEmpty() && !rows.mapTo(hashSetOf()) { it.id }.containsAll(receipts.keys))
                        report("已停止恢复缺少会话的业务操作")
                    for (row in rows) {
                        if (row.pendingOperation == null && row.id !in receipts) continue
                        try {
                            store.locked(row.id) {
                                SessionOperations(db, SystemTimeProvider, ::report).finish(this)
                                for (receipt in receipts[row.id].orEmpty()) {
                                    if (receipt.operationId in state.settled) db.sessionIndex().releaseReceipt(receipt.operationId)
                                    else error("未找到对应的业务决定")
                                }
                            }
                        } catch (e: OperationRejected) {
                            report(e.message ?: "操作未能恢复")
                        }
                    }
                    initialized = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    report("会话初始化失败，已保留原数据，请检查可用空间后重试")
                    throw e
                }
            }
        }
    }

    fun <T> afterReady(source: () -> Flow<T>): Flow<T> = flow {
        ready()
        emitAll(source())
    }.catch { report("会话读取失败，请稍后重试") }.flowOn(Dispatchers.IO)

    suspend fun select(requested: String?, stored: String?): String {
        ready()
        return index.select(requested, stored)
    }

    fun title(id: String) = afterReady { index.title(id).distinctUntilChanged() }

    fun rows() = afterReady { index.observe().map { rows -> rows.filter { it.status == "ok" } } }

    fun <T> observe(id: String, empty: T, query: (SessionState) -> T): Flow<T> {
        if (id.isEmpty()) return flowOf(empty)
        return afterReady {
            store.version(id).map {
                if (files.file(id).isFile) store.read(id, query) else empty
            }.distinctUntilChanged()
        }
    }

    suspend fun <T> read(id: String, query: (SessionState) -> T): T {
        ready()
        return store.read(id, query)
    }

    suspend fun <T> change(id: String, clock: TimeProvider, block: suspend SessionTransaction.() -> T): T {
        ready()
        return store.locked(id) {
            val operations = SessionOperations(db, clock, ::report)
            if (state.pending != null) operations.finish(this)
            val result = write(block)
            if (state.pending != null) operations.finish(this)
            result
        }
    }

    suspend fun <T> create(now: Long, block: suspend SessionTransaction.() -> T): T {
        ready()
        return store.create(now, block = block)
    }

    suspend fun recover(clock: TimeProvider) {
        ready()
        for (row in index.operations()) {
            store.locked(row.id) { SessionOperations(db, clock, ::report).finish(this) }
        }
    }

    suspend fun pending() = withContext(Dispatchers.IO) {
        ready()
        index.pendingTurns()
            .flatMap { row -> store.read(row.id) { it.turns.values.filter { t -> t.status != "terminal" && !t.detachedDraft } } }
    }

    private fun entries() = files.directory.listFiles() ?: throw IOException("无法访问会话目录")

    suspend fun bytes() = withContext(Dispatchers.IO) {
        ready()
        entries().filter { it.extension in setOf("jsonl", "deleting") }.sumOf { it.length() }
    }

    suspend fun delete(id: String) {
        ready()
        store.locked(id) {
            if (state.pending != null) SessionOperations(db, SystemTimeProvider, ::report).finish(this)
            check(state.turns.values.none { it.status == "running" } && state.pending == null) { "正在处理，稍后再删除" }
            val target = File(files.directory, "$id.deleting")
            Files.move(files.file(id).toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            invalidate()
            try {
                syncDirectory(files.directory)
                finishDelete(target)
            } catch (e: Exception) {
                initialized = false
                report("删除未完成，稍后将继续清理")
                throw e
            }
        }
    }

    private suspend fun finishDelete(target: File) {
        val id = target.nameWithoutExtension
        val state = target.inputStream().use { SessionReplay.read(id, it, target) }
        check(state.pending == null)
        val ids = state.turns.values.mapNotNull { turn ->
            turn.captureId ?: JSONObject(turn.params ?: "{}").optLong("retiredCapture").takeIf { it > 0 }
        }
        db.withTransaction {
            ids.chunked(500).forEach { db.conversations().deleteCapture(it) }
            db.sessionIndex().remove(id)
            db.sessionIndex().removeExecuted(id)
        }
        index.forget(id)
        preferences?.edit { if (it[lastSessionKey] == id) it.remove(lastSessionKey) }
        invalidate(id)
        Files.delete(target.toPath())
        syncDirectory(files.directory)
    }

    suspend fun clear() {
        ready()
        store.exclusive {
            val rows = index.all()
            check(rows.all { it.status == "ok" }) { "存在无法核实的会话，已停止清空" }
            check(rows.none { it.pendingOperation != null } && db.sessionIndex().receipts().isEmpty())
            check(rows.none { it.pendingTurn != null &&
                files.read(it.id).turns.values.any { turn -> turn.status == "running" } }) { "正在处理，稍后再清空" }
            store.maintenancePending = true
            try {
                clearing.durableReplace("clear")
                finishClear()
                store.maintenancePending = false
            } catch (e: Exception) {
                initialized = false
                report("清空未完成，请检查存储空间后重试")
                throw e
            }
        }
    }

    private suspend fun finishClear() {
        entries().filter { it.extension in setOf("jsonl", "deleting", "creating") }.forEach {
            Files.delete(it.toPath())
        }
        syncDirectory(files.directory)
        db.withTransaction {
            db.conversations().clearChatQueue()
            db.sessionIndex().clear()
            db.sessionIndex().clearExecuted()
        }
        index.reset()
        preferences?.edit { it.remove(lastSessionKey) }
        invalidate(null)
        Files.delete(clearing.toPath())
        syncDirectory(clearing.parentFile!!)
    }
}
