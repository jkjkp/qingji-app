package cn.jkp.qingji.data.task

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "task_type", indices = [Index(value = ["name"], unique = true)])
data class TaskType(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val rgb: Int,
    @ColumnInfo(name = "create_time") val created: Long = 0,
    @ColumnInfo(name = "update_time") val updated: Long = 0,
)

// 负数保留给内置类型，SQLite 为自定义类型分配正数。
val presetTypes = listOf(
    TaskType(-1, "开发", 0x737780),
    TaskType(-2, "会议", 0x9364D8),
    TaskType(-3, "客户沟通", 0xDB658E),
)

data class TaskStyle(val typeId: Long?, val tentative: Boolean)
