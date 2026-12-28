package cn.jkp.qingji.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 一条 Agent 消息里可交互组件的用户决定过程。
 * 与 [AgentProposalEntity] 分工：本表记录「用户决定」，提案表记录「业务写入及结果」。
 * [blockId] 决定同一条消息内多个组件的渲染顺序；`(message_id, block_id)` 唯一。
 * [responseKey] 是首次决定的唯一凭据，条件更新失败即视为重复点击，不再执行业务写入。
 */
@Entity(
    tableName = "agent_interaction",
    indices = [
        Index(value = ["conversation_id", "decision_status"], name = "idx_agent_interaction_conversation"),
        Index(value = ["turn_id", "decision_status"], name = "idx_agent_interaction_turn"),
        Index(value = ["message_id", "block_id"], name = "uk_agent_interaction_block", unique = true),
        Index(value = ["response_key"], name = "uk_agent_interaction_response", unique = true),
        Index(value = ["batch_id"], name = "idx_agent_interaction_batch"),
    ],
)
data class AgentInteractionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "conversation_id") val conversationId: Long,
    @ColumnInfo(name = "turn_id") val turnId: Long? = null,
    /** 承载该组件的 Agent 消息 */
    @ColumnInfo(name = "message_id") val messageId: Long,
    /** 消息内组件顺序标识 */
    @ColumnInfo(name = "block_id") val blockId: String,
    /** proposal / choice / input / quick_reply */
    val type: String,
    /** 1 表示 Agent 必须等用户决定才能继续 */
    val blocking: Boolean,
    /** pending / answered / confirmed / cancelled / skipped / superseded / expired */
    @ColumnInfo(name = "decision_status") val decisionStatus: String,
    /** none / queued / running / succeeded / partially_succeeded / failed / undone / partially_undone */
    @ColumnInfo(name = "execution_status") val executionStatus: String,
    /** 每次编辑或选择范围变化递增，确认时校验 */
    val revision: Int = 1,
    /** 关联的提案批次 */
    @ColumnInfo(name = "batch_id") val batchId: String? = null,
    /** JSON：问题、选项、字段或操作类型快照 */
    val definition: String,
    /** JSON：编辑与勾选草稿 */
    val draft: String? = null,
    /** JSON：冻结后的最终决定 */
    val response: String? = null,
    /** 最终决定对应的用户消息 */
    @ColumnInfo(name = "response_message_id") val responseMessageId: Long? = null,
    /** 首次决定的唯一凭据 */
    @ColumnInfo(name = "response_key") val responseKey: String? = null,
    /** JSON：执行结果摘要 */
    val result: String? = null,
    @ColumnInfo(name = "error_code") val errorCode: String? = null,
    /** 替代当前交互的新交互 */
    @ColumnInfo(name = "superseded_by") val supersededBy: Long? = null,
    @ColumnInfo(name = "created_time") val createdTime: Long,
    @ColumnInfo(name = "answered_time") val answeredTime: Long? = null,
    @ColumnInfo(name = "resolved_time") val resolvedTime: Long? = null,
    @ColumnInfo(name = "updated_time") val updatedTime: Long,
)
