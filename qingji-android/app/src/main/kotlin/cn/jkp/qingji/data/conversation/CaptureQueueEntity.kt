package cn.jkp.qingji.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 离线或模型不可用时的原文归纳队列；对话不可用时也照常排队。 */
@Entity(
    tableName = "capture_queue",
    indices = [Index(value = ["status", "id"], name = "idx_capture_queue_pending")],
)
data class CaptureQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "raw_text") val rawText: String,
    /** chat / share */
    val source: String,
    /** pending / parsed / failed */
    val status: String,
    @ColumnInfo(name = "fail_reason") val failReason: String? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)
