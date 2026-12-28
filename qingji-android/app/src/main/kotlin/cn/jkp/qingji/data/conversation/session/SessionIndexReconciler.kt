package cn.jkp.qingji.data.conversation.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import java.io.IOException

/** 文件已提交时索引写入失败不回滚文件，也不能向调用方返回“请重试写入”。 */
internal class SessionIndexReconciler(
    private val files: SessionFileStore,
    private val dao: SessionIndexDao,
    private val report: (String) -> Unit,
) {
    private val deferred = MutableStateFlow<Map<String, SessionIndexEntity>>(emptyMap())

    private fun merge(rows: List<SessionIndexEntity>, overrides: Map<String, SessionIndexEntity>) =
        if (overrides.isEmpty()) rows else (rows.filterNot { it.id in overrides } + overrides.values)
            .sortedWith(compareByDescending<SessionIndexEntity> { it.lastActiveTime }.thenByDescending { it.id })

    fun title(id: String) = combine(dao.title(id), deferred) { title, overrides ->
        if (id in overrides) overrides[id]?.title else title
    }

    suspend fun select(requested: String?, stored: String?): String {
        for (id in listOfNotNull(requested, stored)) {
            if (id.isNotEmpty() && (id in deferred.value || dao.available(id) != null)) return id
        }
        // 索引写入失败时按内存中的最近活动时间选择，不能丢掉刚提交的会话。
        return if (deferred.value.isEmpty()) dao.latest().orEmpty()
        else all().firstOrNull { it.status == "ok" }?.id.orEmpty()
    }

    fun observe() = combine(dao.observe(), deferred, ::merge)
    suspend fun all() = merge(dao.all(), deferred.value)
    // 索引写失败时，内存覆盖可能新增或取消待处理状态，必须合并后再过滤一次。
    suspend fun operations() = merge(dao.operations(), deferred.value)
        .filter { it.status == "ok" && it.pendingOperation != null }
    suspend fun pendingTurns() = merge(dao.pendingTurns(), deferred.value)
        .filter { it.status == "ok" && it.pendingTurn != null && it.pendingOperation == null }

    fun forget(id: String) = deferred.update { it - id }
    fun reset() { deferred.value = emptyMap() }

    suspend fun committed(state: SessionState) {
        val row = state.index()
        try {
            dao.put(row)
            forget(row.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            deferred.update { it + (row.id to row) }
            report("会话已保存，索引待修复")
        }
    }

    /** 初始化或独占维护期间调用。禁止将读取失败当成空目录。 */
    suspend fun reconcile(selected: String? = null) {
        val dir = files.directory
        if (dir.mkdirs()) syncDirectory(dir.parentFile!!)
        val entries = dir.listFiles() ?: throw IOException("无法读取会话目录")
        val rows = dao.checks().associateBy { it.id }.toMutableMap()
        val outstanding = dao.receipts().mapTo(mutableSetOf()) { it.sessionId }
        val urgent = ArrayList<String>()
        val ordinary = ArrayList<String>()
        for (entry in entries) {
            if (entry.extension != "jsonl") continue
            val id = entry.nameWithoutExtension
            if (!entry.isFile || runCatching { sessionUuid(id) }.isFailure) {
                report("发现无法识别的会话文件，已保留")
                continue
            }
            val old = rows[id]
            if (id == selected || old == null || old.status != "ok" || old.pendingTurn != null ||
                old.pendingOperation != null || id in outstanding || old.committedOffset != old.fileSize) {
                urgent.add(id)
            } else ordinary.add(id)
        }
        // 优先核对最近会话及未结事务。普通文件分批并行读尾，严格在全部校验后开放写入。
        for (ids in listOf(urgent, ordinary)) {
            for (batch in ids.chunked(128)) {
                val tails = if (batch.size < 32) batch.map { files.tail(it) } else coroutineScope {
                    batch.chunked(32).map { group ->
                        async(Dispatchers.IO) { group.map { files.tail(it) } }
                    }.awaitAll().flatten()
                }
                val changed = batch.mapIndexedNotNull { i, id ->
                    val old = rows.remove(id)
                    val tail = tails[i]
                    if (old != null && old.status == "ok" && old.fileSize == tail.size &&
                        old.committedOffset == tail.size && tail.txId != null && old.lastTxId == tail.txId &&
                        old.pendingTurn == null && old.pendingOperation == null && id !in outstanding) null
                    else try {
                        files.read(id).index(tail.size)
                    } catch (e: SessionDamage) {
                        report(e.message.orEmpty())
                        SessionIndexEntity(id, fileSize = tail.size, status = if (e.unsupported) "unsupported" else "damaged")
                    }
                }
                if (changed.isNotEmpty()) dao.putBatch(changed)
            }
        }
        for (orphan in rows.values) {
            if (orphan.id in outstanding || orphan.pendingOperation != null) {
                dao.markMissing(orphan.id)
                report("未结操作缺少对应会话，已停止自动恢复")
            } else {
                dao.remove(orphan.id)
                report("会话文件缺失，已清理失效索引")
            }
        }
        reset()
    }
}
