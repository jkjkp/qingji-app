package cn.jkp.qingji.data.database

import androidx.room.withTransaction
import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.domain.DeletePlan
import cn.jkp.qingji.domain.DeleteStore
import cn.jkp.qingji.domain.UndoDeletion

private const val CHANGED = "记录已变化，请重新核对后再删除"

/** 同类记录共享事务边界。分段读取控制 SQL 参数数量，写入及活动事件全部成功才提交。 */
internal fun <T> QingjiDatabase.deletionStore(
    kind: DeleteKind,
    load: (List<Long>) -> List<T>,
    key: (T) -> Long,
    title: (T) -> String,
    impact: (List<T>) -> String,
    remove: (T, Long) -> Long,
    restore: (Long, Long) -> Unit,
    beforeRestore: (List<Long>) -> Unit = {},
): DeleteStore {
    // 同一进程内保证相邻批次版本递增，包括系统时钟回拨及同名标签重新启用。
    var lastVersion = 0L
    return DeleteStore { selection ->
        require(selection.isNotEmpty())
        val ids = selection.toList()
        fun read(): List<T> {
            val indexed = ids.chunked(500).flatMap(load).associateBy(key)
            return ids.map { requireNotNull(indexed[it]) { CHANGED } }
        }
        fun undo(tokens: Map<Long, Long>): UndoDeletion = {
            withTransaction {
                beforeRestore(tokens.keys.toList())
                tokens.forEach { (id, token) -> restore(id, token) }
            }
        }
        withTransaction {
            val rows = read()
            val details = impact(rows)
            val samples = rows.take(3).map { title(it).replace('\n', ' ').take(64) }
            DeletePlan(kind, rows.size, samples, details) {
                val tokens = withTransaction {
                    val current = read()
                    require(current == rows && impact(current) == details) { CHANGED }
                    val minimum = Math.addExact(lastVersion, 1)
                    current.associate { key(it) to remove(it, minimum) }.also {
                        lastVersion = it.values.max()
                    }
                }
                undo(tokens)
            }
        }
    }
}
