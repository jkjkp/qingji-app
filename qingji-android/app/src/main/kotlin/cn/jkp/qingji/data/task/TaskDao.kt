package cn.jkp.qingji.data.task

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 打卡采用 REPLACE。行号仅辅助识别同毫秒再次写入，不替代时刻、规则和完成状态。 */
data class StoredOccurrence(@Embedded val value: TaskCompletion, val generation: Long)

@Dao
interface TaskDao {
    @Query("SELECT COUNT(*) FROM task WHERE is_deleted=0 AND trim(title)=trim(:title) COLLATE NOCASE")
    fun countActiveTitle(title: String): Int

    @Query("SELECT * FROM task WHERE id IN (:ids) AND is_deleted=0")
    fun forDeletion(ids: List<Long>): List<TaskEntity>

    @Query("SELECT reminder_plan FROM task WHERE is_deleted=0 AND reminder_plan IS NOT NULL ORDER BY update_time DESC, id DESC LIMIT 80")
    suspend fun recentReminderPlans(): List<String>

    @Query("SELECT * FROM task_type ORDER BY id") fun types(): Flow<List<TaskType>>
    @Query("SELECT * FROM task_type WHERE id=:id") suspend fun type(id: Long): TaskType?
    @Query("SELECT * FROM task_type WHERE name=:name") suspend fun typeByName(name: String): TaskType?
    @Insert suspend fun insertType(type: TaskType): Long
    @Update suspend fun updateType(type: TaskType): Int

    @RawQuery
    suspend fun weekSummary(query: SupportSQLiteQuery): WeekSummary

    @Query("SELECT COUNT(*) FROM task_completion WHERE taskId=:id AND slot LIKE 'Q:%' AND undone=0 AND completedAt>=:start AND completedAt<:end")
    suspend fun quotaCount(id: Long, start: Long, end: Long): Int
    @Query("SELECT * FROM task_completion WHERE undone=0 ORDER BY completedAt DESC")
    fun completions(): Flow<List<TaskCompletion>>
    @Query("SELECT * FROM task_completion WHERE undone=0 AND " +
        "((slot BETWEEN :first AND :last) OR (slot LIKE 'Q:%' AND completedAt>=:fromMs AND completedAt<:untilMs)) " +
        "ORDER BY taskId,completedAt,slot")
    suspend fun windowMarks(first: String, last: String, fromMs: Long, untilMs: Long): List<TaskCompletion>
    @Query("SELECT * FROM task_completion WHERE taskId=:id AND slot=:slot")
    suspend fun occurrence(id: Long, slot: String): TaskCompletion?
    @Query("SELECT task_completion.*, rowid AS generation FROM task_completion WHERE taskId=:id AND slot=:slot")
    suspend fun storedOccurrence(id: Long, slot: String): StoredOccurrence?
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun record(row: TaskCompletion)
    @Insert fun insert(task: TaskEntity): Long
    @Update fun update(task: TaskEntity): Int
    @Query("SELECT * FROM task WHERE id = :id") fun findById(id: Long): TaskEntity?
    @Query("SELECT * FROM task WHERE is_deleted = 0 ORDER BY due_date IS NULL, due_date, due_time, create_time")
    fun findActive(): List<TaskEntity>
    @Query("SELECT * FROM task WHERE is_deleted = 0 ORDER BY due_date IS NULL, due_date, due_time, create_time")
    fun observeActive(): Flow<List<TaskEntity>>
    @Query("UPDATE task SET title = :title, note = :note, update_time = :now WHERE id = :id AND is_deleted = 0")
    fun editText(id: Long, title: String, note: String?, now: Long): Int
    @Query("UPDATE task SET title = :title, update_time = :now WHERE id = :id AND is_deleted = 0")
    fun rename(id: Long, title: String, now: Long): Int
    @Query("UPDATE task SET title = :title, note = :note, start_date = :startDate, start_time = :startTime, due_date = :dueDate, due_time = :dueTime, update_time = :now WHERE id = :id AND is_deleted = 0")
    fun editDetails(id: Long, title: String, note: String?, startDate: String?, startTime: String?, dueDate: String?, dueTime: String?, now: Long): Int
    @Query("UPDATE task SET completed_time = :completedTime, update_time = :now WHERE id = :id AND is_deleted = 0 AND repeat_rule IS NULL")
    fun setCompleted(id: Long, completedTime: Long?, now: Long): Int
    @Query("UPDATE task SET is_deleted = 1, delete_time = :now, update_time = :now WHERE id = :id AND is_deleted = 0")
    fun markDeleted(id: Long, now: Long): Int
    @Query("UPDATE task SET is_deleted = 0, delete_time = NULL, update_time = :now WHERE id = :id AND is_deleted = 1")
    fun restoreDeleted(id: Long, now: Long): Int
}
