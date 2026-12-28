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
}
