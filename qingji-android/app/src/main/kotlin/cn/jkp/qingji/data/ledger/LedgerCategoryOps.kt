package cn.jkp.qingji.data.ledger

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 每个类别当前关联的未删除账目数，供类别管理与合并确认展示。 */
fun LedgerRepository.observeCategoryUsage(): Flow<Map<Long, Int>> =
    categories.observeUsage().map { rows -> rows.associate { it.categoryId to it.total } }

/**
 * 把源类别并入目标类别：历史账目（含退款）改挂到目标类别，统计随之归并；源类别软删除保留记录。
 * 净支出、结余与逐笔金额不变，只是分类维度换了名字。
 */
suspend fun LedgerRepository.mergeCategory(sourceId: Long, targetId: Long) {
    require(sourceId != targetId) { "不能合并到自身" }
    db.withTransaction {
        val source = requireNotNull(categories.find(sourceId)) { "类别不存在" }
        val target = requireNotNull(categories.find(targetId)) { "类别不存在" }
        require(!source.isDeleted) { "类别已删除" }
        require(!target.isDeleted) { "目标类别已删除" }
        val now = time.nowMillis()
        categories.reassignEntries(sourceId, targetId, now)
        check(categories.update(source.copy(isDeleted = true, deleteTime = now, updateTime = now)) == 1)
    }
}

/** 从「已删除」区恢复类别；同名类别仍在使用时拒绝。 */
suspend fun LedgerRepository.restoreDeletedCategory(id: Long) {
    db.withTransaction {
        val old = requireNotNull(categories.find(id)) { "类别不存在" }
        require(old.isDeleted) { "类别未删除" }
        require(categories.byName(old.name).none { it.id != id && !it.isDeleted }) { "已有同名类别" }
        check(categories.update(old.copy(isDeleted = false, deleteTime = null, updateTime = time.nowMillis())) == 1)
    }
}

/** 彻底清除已删除的类别；仍有账目引用（含已删除账目）时拒绝，需先合并到其他类别。 */
suspend fun LedgerRepository.purgeCategory(id: Long) {
    db.withTransaction {
        val old = requireNotNull(categories.find(id)) { "类别不存在" }
        require(old.isDeleted) { "只能彻底清除已删除的类别" }
        require(categories.totalEntryCount(id) == 0) { "仍有账目使用此类别，先合并到其他类别" }
        check(categories.deleteDeletedRow(id) == 1)
    }
}
