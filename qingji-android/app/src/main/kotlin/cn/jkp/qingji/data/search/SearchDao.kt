package cn.jkp.qingji.data.search

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.RawQuery
import androidx.room.Query
import androidx.sqlite.db.SupportSQLiteQuery

/**
 * UNION ALL 的统一投影：三类记录都映射成同一种行，缺的字段留空。
 * 列名与 SQL 别名一一对应，Room 按名取值。
 */
data class SearchRow(
    val kind: String,
    val id: Long,
    val title: String?,
    val snippet: String?,
    @ColumnInfo(name = "amount_fen") val amountFen: Long,
    @ColumnInfo(name = "entry_type") val entryType: String?,
    @ColumnInfo(name = "is_refund") val isRefund: Int,
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "occurred_time") val occurredTime: Long?,
    @ColumnInfo(name = "due_date") val dueDate: String?,
    @ColumnInfo(name = "due_time") val dueTime: String?,
    @ColumnInfo(name = "completed_time") val completedTime: Long?,
    @ColumnInfo(name = "update_time") val updateTime: Long,
    val tier: Int,
)

data class SearchKindCount(val kind: String, val total: Int)

data class IdeaTagCount(val id: Long, val name: String, val hidden: Boolean, val total: Int)
data class IdeaResultTag(val ideaId: Long, val id: Long, val name: String, val hidden: Boolean)

/**
 * 只读查询入口。筛选组合与排序档位都在 [SearchSql] 里拼固定片段，
 * 用户输入一律以绑定参数传入，不经这里拼接。
 */
@Dao
interface SearchDao {
    @Query("""SELECT t.id, t.name, t.is_deleted AS hidden, COUNT(*) AS total
        FROM idea_tag t JOIN idea_tag_link l ON t.id = l.tag_id
        JOIN idea i ON i.id = l.idea_id
        WHERE l.is_deleted = 0 AND i.is_deleted = 0
        GROUP BY t.id ORDER BY total DESC, t.id""")
    suspend fun ideaTagCounts(): List<IdeaTagCount>

    @Query("""SELECT COUNT(*) FROM idea i WHERE i.is_deleted = 0 AND NOT EXISTS
        (SELECT 1 FROM idea_tag_link l JOIN idea_tag t ON t.id = l.tag_id
        WHERE l.idea_id = i.id AND l.is_deleted = 0)""")
    suspend fun untaggedCount(): Int

    @Query("""SELECT l.idea_id AS ideaId, t.id, t.name, t.is_deleted AS hidden
        FROM idea_tag_link l JOIN idea_tag t ON t.id = l.tag_id
        WHERE l.idea_id IN (:ids) AND l.is_deleted = 0 ORDER BY t.id""")
    suspend fun resultTags(ids: List<Long>): List<IdeaResultTag>

    @RawQuery suspend fun rows(query: SupportSQLiteQuery): List<SearchRow>

    @RawQuery suspend fun counts(query: SupportSQLiteQuery): List<SearchKindCount>
}
