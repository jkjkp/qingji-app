package cn.jkp.qingji.data.ledger

import androidx.room.*
import cn.jkp.qingji.domain.ledger.TrendSample
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** [net] is 结余 = 收入 − 支出, i.e. the price of the month's cash flow, signed like the list rows. */
data class LedgerTotals(val expense: Long = 0, val income: Long = 0, val net: Long = 0, val count: Long = 0)
data class CategoryAmount(val id: Long, val name: String, val amount: Long)

data class DeleteAmounts(val expense: Long, val income: Long, val refunds: Long)

private const val ENTRIES = "SELECT * FROM ledger_entry WHERE is_deleted = 0 AND occurred_time >= :start AND occurred_time < :end ORDER BY occurred_time DESC, id DESC"

private const val TOTALS = """SELECT COALESCE(SUM(CASE WHEN entry_type = 'expense' THEN amount_fen ELSE 0 END), 0) AS expense,
        COALESCE(SUM(CASE WHEN entry_type = 'income' THEN amount_fen ELSE 0 END), 0) AS income,
        COALESCE(SUM(CASE WHEN entry_type = 'expense' THEN -amount_fen ELSE amount_fen END), 0) AS net,
        COUNT(*) AS count FROM ledger_entry WHERE is_deleted = 0 AND occurred_time >= :start AND occurred_time < :end
        AND (:category IS NULL OR category_id = :category)"""

private const val CATEGORIES = """SELECT c.id, c.name, SUM(CASE WHEN e.entry_type = 'expense' THEN e.amount_fen ELSE -e.amount_fen END) AS amount
        FROM ledger_entry e JOIN ledger_category c ON e.category_id = c.id
        WHERE e.is_deleted = 0 AND e.occurred_time >= :start AND e.occurred_time < :end
        AND (e.entry_type = 'expense' OR (:gross = 0 AND e.is_refund = 1))
        GROUP BY c.id, c.name ORDER BY amount DESC, c.id"""

@Dao
interface LedgerDao {
    @RawQuery fun readCounts(query: SupportSQLiteQuery): LedgerCounts
    @RawQuery fun readMatches(query: SupportSQLiteQuery): List<LedgerMatch>
    @RawQuery fun readTrendSamples(query: SupportSQLiteQuery): List<TrendSample>
    @RawQuery fun readPoints(query: SupportSQLiteQuery): List<CategoryAmount>
    @RawQuery fun readVersion(query: SupportSQLiteQuery): android.database.Cursor

    @Query("""SELECT COALESCE(SUM(CASE WHEN entry_type='expense' THEN amount_fen ELSE 0 END),0) AS expense,
        COALESCE(SUM(CASE WHEN entry_type='income' THEN amount_fen ELSE 0 END),0) AS income,
        COALESCE(SUM(CASE WHEN is_refund=1 THEN amount_fen ELSE 0 END),0) AS refunds
        FROM ledger_entry WHERE id IN (:ids)""")
    fun deleteAmounts(ids: List<Long>): DeleteAmounts

    @Query("SELECT * FROM ledger_entry WHERE id IN (:ids) AND is_deleted=0")
    fun forDeletion(ids: List<Long>): List<LedgerEntryEntity>

    @Query("""SELECT 0 AS id, strftime('%Y-%m-%d',occurred_time/1000,'unixepoch','localtime') AS name,
      SUM(CASE WHEN entry_type='expense' THEN amount_fen ELSE 0 END) AS amount FROM ledger_entry
      WHERE is_deleted=0 AND occurred_time>=:start AND occurred_time<:end AND (:category IS NULL OR category_id=:category)
      GROUP BY name ORDER BY name""")
    suspend fun daily(start: Long,end: Long,category: Long?): List<CategoryAmount>
    @Insert fun insert(entry: LedgerEntryEntity): Long
    @Update fun update(entry: LedgerEntryEntity): Int
    @Query("SELECT * FROM ledger_entry WHERE id = :id") fun find(id: Long): LedgerEntryEntity?
    @Query("SELECT COALESCE(SUM(amount_fen), 0) FROM ledger_entry WHERE is_deleted = 0") fun activeAmount(): Long
    @Query(ENTRIES)
    fun entriesInPeriod(start: Long, end: Long): List<LedgerEntryEntity>
    @Query(ENTRIES)
    fun observeEntries(start: Long, end: Long): Flow<List<LedgerEntryEntity>>
    @Query("SELECT * FROM ledger_entry WHERE is_deleted = 0 AND category_id = :categoryId ORDER BY occurred_time DESC, id DESC")
    fun observeCategoryEntries(categoryId: Long): Flow<List<LedgerEntryEntity>>
    @Query(TOTALS)
    fun periodTotals(start: Long, end: Long, category: Long? = null): LedgerTotals
    @Query(TOTALS)
    fun observeTotals(start: Long, end: Long, category: Long? = null): Flow<LedgerTotals>
    @Query(CATEGORIES)
    fun categoryAmounts(start: Long, end: Long, gross: Boolean): List<CategoryAmount>
    @Query(CATEGORIES)
    fun observeCategoryAmounts(start: Long, end: Long, gross: Boolean = false): Flow<List<CategoryAmount>>
    @Query("UPDATE ledger_entry SET is_deleted = 0, delete_time = NULL, update_time = :now WHERE id = :id AND is_deleted = 1 AND delete_time = :token")
    fun restore(id: Long, token: Long, now: Long): Int
}
