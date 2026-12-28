package cn.jkp.qingji.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 会话流水，只追加不删除；[isCompacted] 只标记已被摘要覆盖。
 * 工具消息 [content] 留空、结果只写 [payload]，同一份结果不存两遍。
 * `seq` 分配与插入必须同一事务，唯一索引只是结果约束。
 */
@Entity(
    tableName = "agent_message",
    indices = [
        Index(value = ["conversation_id", "seq"], name = "uk_agent_message_conversation_seq", unique = true),
        Index(
            value = ["conversation_id", "id"],
            name = "idx_agent_message_page",
            orders = [Index.Order.ASC, Index.Order.DESC],
        ),
        Index(value = ["turn_id", "id"], name = "idx_agent_message_turn"),
        Index(value = ["action_key"], name = "uk_agent_message_action", unique = true),
        // 会话列表预览按 (conversation_id, role) 倒序取最近一条，避免回表过滤其他角色。
        Index(value = ["conversation_id", "role", "seq"], name = "idx_agent_message_conv_role_seq"),
    ],
)
data class AgentMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "conversation_id") val conversationId: Long,
    @ColumnInfo(name = "turn_id") val turnId: Long? = null,
    val seq: Long,
    /** user / assistant / tool */
    val role: String,
    /** message / tool_call / summary / interaction_response / action_response / execution_result */
    val kind: String,
    /** pending / complete / failed */
    val status: String,
    @ColumnInfo(name = "tool_call_id") val toolCallId: String? = null,
    /** 正文 Markdown；工具消息留空 */
    val content: String? = null,
    /** JSON：工具参数、结果、refs、chart_spec */
    val payload: String? = null,
    /** 交互回复所关联的 Agent 消息 */
    @ColumnInfo(name = "reply_to_message_id") val replyToMessageId: Long? = null,
    /** 交互回复所关联的交互 */
    @ColumnInfo(name = "interaction_id") val interactionId: Long? = null,
    /** 需要防重的用户动作凭据 */
    @ColumnInfo(name = "action_key") val actionKey: String? = null,
    @ColumnInfo(name = "is_compacted", defaultValue = "0") val isCompacted: Boolean = false,
    @ColumnInfo(name = "token_estimate") val tokenEstimate: Int? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)
