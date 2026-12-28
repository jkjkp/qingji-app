package cn.jkp.qingji.data.task

import androidx.room.*

@Entity(tableName = "task_completion", primaryKeys = ["taskId","slot"])
data class TaskCompletion(val taskId: Long, val slot: String, val rule: String, val completedAt: Long, val undone: Boolean = false)
