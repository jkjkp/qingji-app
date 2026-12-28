package cn.jkp.qingji.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 待提交的写操作提案；直接执行的写入也走这里并直接置为 `done`，审计、幂等与撤销共用一套机制。
 * [requestId] 由代码在工具调用发出前生成并持久化，用于崩溃重放时去重。
 */
@Entity(
    tableName = "agent_proposal",
    indices = [
        Index(
            value = ["conversation_id", "request_id"],
            name = "uk_agent_proposal_conversation_request",
            unique = true,
        ),
        Index(value = ["turn_id", "status"], name = "idx_agent_proposal_turn"),
        Index(value = ["batch_id"], name = "idx_agent_proposal_batch"),
    ],
)
data class AgentProposalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "conversation_id") val conversationId: Long,
    @ColumnInfo(name = "turn_id") val turnId: Long? = null,
    @ColumnInfo(name = "request_id") val requestId: String,
    val tool: String,
    /** task / entry / idea */
    @ColumnInfo(name = "target_type") val targetType: String? = null,
    @ColumnInfo(name = "target_id") val targetId: Long? = null,
    /** JSON：字段、变更前快照 */
    val payload: String,
    /** queued / placed / done / undone / cancelled / failed */
    val status: String,
    @ColumnInfo(name = "batch_id") val batchId: String? = null,
    @ColumnInfo(name = "error_code") val errorCode: String? = null,
    @ColumnInfo(name = "resolved_time") val resolvedTime: Long? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)
