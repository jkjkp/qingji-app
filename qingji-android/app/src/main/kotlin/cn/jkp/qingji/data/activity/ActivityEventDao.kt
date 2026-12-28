package cn.jkp.qingji.data.activity

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class DailyActivityCount(
    @ColumnInfo(name = "day") val day: String,
    @ColumnInfo(name = "count") val count: Int,
)

@Dao
interface ActivityEventDao {
    @Query("SELECT COALESCE(MAX(id),0) FROM activity_event") fun latest(): Long
    @Query("UPDATE activity_event SET source = 'ai' WHERE id > :after") fun markAi(after: Long)
    @Insert fun insert(event: ActivityEventEntity): Long

    /** 撤销删除：撤回该记录最近一条删除事件，净计数不变。 */
    @Query(
        "DELETE FROM activity_event WHERE id = (SELECT MAX(id) FROM activity_event " +
            "WHERE kind = :kind AND entity_id = :entityId AND action = 'delete')",
    )
    fun removeLatestDelete(kind: String, entityId: Long): Int

    @Query(
        "SELECT local_date AS day, COUNT(*) AS count FROM activity_event " +
            "WHERE local_date >= :from AND kind IN (:kinds) GROUP BY local_date",
    )
    fun observeDaily(from: String, kinds: List<String>): Flow<List<DailyActivityCount>>

    /** 单次查询确保汇总、详情可用性与操作列表一致，旧事件只取有限长度的原记录片段。 */
    @Query("""
        SELECT e.*, totals.*,
            COALESCE(t.is_deleted, l.is_deleted, i.is_deleted) AS deleted,
            CASE WHEN e.snapshot IS NULL THEN substr(COALESCE(t.title, i.content, l.title, l.note,
                CASE WHEN l.is_refund = 1 THEN '退款' WHEN l.entry_type = 'income' THEN '收入'
                     WHEN l.entry_type = 'expense' THEN '支出' END), 1, 97) END AS fallbackTitle,
            CASE WHEN l.entry_type = 'expense' THEN -l.amount_fen ELSE l.amount_fen END AS fallbackAmount,
            substr(c.name, 1, 24) AS fallbackCategory
        FROM activity_event e
        LEFT JOIN task t ON e.kind = 'task' AND e.entity_id = t.id
        LEFT JOIN ledger_entry l ON e.kind = 'ledger' AND e.entity_id = l.id
        LEFT JOIN ledger_category c ON e.snapshot IS NULL AND l.category_id = c.id
        LEFT JOIN idea i ON e.kind = 'idea' AND e.entity_id = i.id
        CROSS JOIN (
            SELECT COUNT(*) AS total, COUNT(CASE WHEN kind = 'task' THEN 1 END) AS tasks,
                   COUNT(CASE WHEN kind = 'ledger' THEN 1 END) AS ledger,
                   COUNT(CASE WHEN kind = 'idea' THEN 1 END) AS ideas
            FROM activity_event WHERE local_date = :day AND kind IN (:kinds)
        ) totals
        WHERE e.local_date = :day AND e.kind IN (:kinds)
        ORDER BY e.occurred_time DESC, e.id DESC
    """)
    fun observeDay(day: String, kinds: List<String>): Flow<List<DayRow>>
}

data class DayCounts(val total: Int, val tasks: Int, val ledger: Int, val ideas: Int)

data class DayRow(
    @Embedded val event: ActivityEventEntity,
    @Embedded val counts: DayCounts,
    val deleted: Boolean?,
    val fallbackTitle: String?,
    val fallbackAmount: Long?,
    val fallbackCategory: String?,
)
