package cn.jkp.qingji.data.task

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "task", indices = [Index(value = ["is_deleted", "due_date", "due_time", "create_time"], name = "idx_task_active_due")])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "repeat_rule") val repeatRule: String? = null,
    @ColumnInfo(name = "start_reminder", defaultValue = "0") val startReminder: Boolean = false,
    @ColumnInfo(name = "due_reminder", defaultValue = "0") val dueReminder: Boolean = false,
    val note: String? = null,
    @ColumnInfo(name = "start_date") val startDate: String? = null,
    @ColumnInfo(name = "start_time") val startTime: String? = null,
    @ColumnInfo(name = "due_date") val dueDate: String? = null,
    @ColumnInfo(name = "due_time") val dueTime: String? = null,
    @ColumnInfo(name = "completed_time") val completedTime: Long? = null,
    @ColumnInfo(name = "is_deleted", defaultValue = "0") val isDeleted: Boolean = false,
    @ColumnInfo(name = "delete_time") val deleteTime: Long? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
    @ColumnInfo(name = "type_id") val typeId: Long? = null,
    @ColumnInfo(defaultValue = "0") val tentative: Boolean = false,
    @ColumnInfo(name = "reminder_plan") val reminderPlan: String? = null,
)
