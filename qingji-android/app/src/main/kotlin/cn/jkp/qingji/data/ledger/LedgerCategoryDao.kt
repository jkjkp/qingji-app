package cn.jkp.qingji.data.ledger

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface LedgerCategoryDao {
    @Query("SELECT * FROM ledger_category WHERE id IN (:ids) AND is_deleted=0")
    fun forDeletion(ids: List<Long>): List<LedgerCategoryEntity>

    @Query("SELECT * FROM ledger_category ORDER BY sort_order, id") fun observeAll(): Flow<List<LedgerCategoryEntity>>
    @Query("SELECT * FROM ledger_category WHERE id = :id") fun find(id: Long): LedgerCategoryEntity?
    @Query("SELECT * FROM ledger_category WHERE name = :name ORDER BY is_deleted, id LIMIT 1") fun findName(name: String): LedgerCategoryEntity?
    @Query("SELECT * FROM ledger_category WHERE name = :name") fun byName(name: String): List<LedgerCategoryEntity>
    @Query("SELECT COUNT(*) FROM ledger_entry WHERE category_id = :id AND is_deleted = 0") fun activeEntryCount(id: Long): Int
    @Insert fun insert(category: LedgerCategoryEntity): Long
    @Update fun update(category: LedgerCategoryEntity): Int

    /** 已删除类别之后是否还有账目引用（含已删除账目，撤销删除时要能看到原类别）。 */
    @Query("SELECT COUNT(*) FROM ledger_entry WHERE category_id = :id") fun totalEntryCount(id: Long): Int
    @Query("UPDATE ledger_entry SET category_id = :targetId, update_time = :now WHERE category_id = :sourceId")
    fun reassignEntries(sourceId: Long, targetId: Long, now: Long): Int
    @Query("SELECT category_id AS categoryId, COUNT(*) AS total FROM ledger_entry WHERE is_deleted = 0 GROUP BY category_id")
    fun observeUsage(): Flow<List<CategoryUsage>>
    @Query("DELETE FROM ledger_category WHERE id = :id AND is_deleted = 1") fun deleteDeletedRow(id: Long): Int
}

data class CategoryUsage(val categoryId: Long, val total: Int)
