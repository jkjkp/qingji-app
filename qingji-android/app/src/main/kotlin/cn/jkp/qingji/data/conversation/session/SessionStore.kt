package cn.jkp.qingji.data.conversation.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 不绑定 JVM 线程，等待独占清空时停止接收新写入，取消等待不会遗留读锁。 */
private class SessionGate {
    private val entrance = Mutex()
    private var readers = 0
    private var drained = CompletableDeferred<Unit>().apply { complete(Unit) }

    suspend fun <T> shared(block: suspend () -> T): T {
        entrance.withLock {
            synchronized(this) { if (readers++ == 0) drained = CompletableDeferred() }
        }
        return try {
            block()
        } finally {
            synchronized(this) { if (--readers == 0) drained.complete(Unit) }
        }
    }

    suspend fun <T> exclusive(block: suspend () -> T): T = entrance.withLock {
        drained.await()
        block()
    }
}

/** 锁和版本号归整个存储实例所有，不能因缓存淘汰而换锁。 */
internal class SessionStore(
    val files: SessionFileStore,
    private val onCommit: suspend (SessionState) -> Unit = {},
) {
    private val gate = SessionGate()
    @Volatile var maintenancePending = false
    private class Slot {
        val mutex = Mutex()
        val version = MutableStateFlow(0L)
        var uncertain = false
    }
    private val slots = ConcurrentHashMap<String, Slot>()
    private val cache = object : LinkedHashMap<String, SessionState>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SessionState>) = size > 3
    }

    fun trimCache() = synchronized(cache) { cache.clear() }

    fun version(id: String): StateFlow<Long> = slots.getOrPut(sessionUuid(id)) { Slot() }.version

    suspend fun <T> exclusive(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        gate.exclusive {
            synchronized(cache) { cache.clear() }
            try { block() } finally { slots.values.forEach { it.version.value++ } }
        }
    }

    suspend fun <T> create(createdAt: Long, id: String = UUID.randomUUID().toString(),
                           block: suspend SessionTransaction.() -> T): T =
        locked(id, createdAt) { write(block) }

    suspend fun <T> read(id: String, block: (SessionState) -> T): T = locked(id) { block(state) }

    suspend fun <T> write(id: String, block: suspend SessionTransaction.() -> T): T = locked(id) { write(block) }

    suspend fun <T> locked(id: String, createAt: Long? = null, block: suspend Handle.() -> T): T =
        withContext(Dispatchers.IO) {
            gate.shared {
                check(!maintenancePending) { "请先完成历史清理或覆盖恢复" }
                val slot = slots.getOrPut(sessionUuid(id)) { Slot() }
                slot.mutex.withLock {
                    val initial = when {
                        createAt != null -> {
                            check(!files.file(id).exists())
                            SessionState(id, createAt)
                        }
                        slot.uncertain -> files.verify(id).also {
                            onCommit(it)
                            slot.version.value++
                            slot.uncertain = false
                        }
                        else -> {
                            check(files.file(id).isFile) { "会话已不存在" }
                            synchronized(cache) { cache[id] } ?: files.read(id)
                        }
                    }
                    val handle = Handle(initial)
                    try {
                        val result = handle.block()
                        if (!handle.deleted) synchronized(cache) { cache[id] = initial }
                        result
                    } catch (e: Throwable) {
                        synchronized(cache) { cache.remove(id) }
                        throw e
                    }
                }
            }
        }

    inner class Handle internal constructor(val state: SessionState) {
        private val slot = slots.getValue(state.id)
        var deleted = false
            private set

        fun invalidate() {
            deleted = true
            synchronized(cache) { cache.remove(state.id) }
            slot.version.value++
        }

        suspend fun <T> write(block: suspend SessionTransaction.() -> T): T {
            check(!deleted)
            val tx = SessionTransaction(state)
            val result = tx.block()
            if (tx.events.isEmpty()) {
                check(state.offset > 0)
                return result
            }
            withContext(NonCancellable) {
                state.validate(tx.events)
                try {
                    files.commit(tx)
                } catch (e: Exception) {
                    slot.uncertain = files.file(state.id).exists()
                    throw e
                }
                slot.version.value++
                onCommit(state)
            }
            return result
        }
    }
}
