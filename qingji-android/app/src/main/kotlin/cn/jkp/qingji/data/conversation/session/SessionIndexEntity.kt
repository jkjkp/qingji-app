package cn.jkp.qingji.data.conversation.session

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "session_index", indices = [Index("last_active_time")])
data class SessionIndexEntity(
    @PrimaryKey val id: String,
    val title: String? = null,
    val preview: String? = null,
    @ColumnInfo(name = "last_active_time") val lastActiveTime: Long = 0,
    @ColumnInfo(name = "create_time") val createTime: Long = 0,
    @ColumnInfo(name = "update_time") val updateTime: Long = 0,
    @ColumnInfo(name = "pending_turn") val pendingTurn: Long? = null,
    @ColumnInfo(name = "pending_operation") val pendingOperation: String? = null,
    @ColumnInfo(name = "file_size") val fileSize: Long = 0,
    @ColumnInfo(name = "committed_offset") val committedOffset: Long = 0,
    @ColumnInfo(name = "last_tx_id") val lastTxId: String? = null,
    val status: String = "ok",
)

internal fun SessionState.index(fileSize: Long = offset) = SessionIndexEntity(
    id, title, preview, lastActiveTime, createdAt, updatedAt,
    pendingTurn?.id, pending?.operationId,
    fileSize, offset, lastTxId,
)

/** 不对 session_index 建外键。重建缓存不能损坏业务执行凭据。 */
@Entity(tableName = "agent_execution", indices = [Index("session_id")])
data class AgentExecution(
    @PrimaryKey @ColumnInfo(name = "operation_id") val operationId: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    val kind: String,
    @ColumnInfo(name = "request_hash") val requestHash: String,
    @ColumnInfo(name = "committed_at") val committedAt: Long,
    val receipt: String?,
)
