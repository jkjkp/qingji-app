package cn.jkp.qingji.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 一次发送到模型自然结束的回合。恢复时按 `status != terminal` 判断续跑，
 * 并使用本表记录的 [model] / [endpoint] / [params]，不读当前设置。
 */
@Entity(
    tableName = "agent_turn",
    indices = [
        Index(value = ["status", "id"], name = "idx_agent_turn_recover"),
        Index(
            value = ["conversation_id", "id"],
            name = "idx_agent_turn_conversation",
            orders = [Index.Order.ASC, Index.Order.DESC],
        ),
    ],
)
data class AgentTurnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "conversation_id") val conversationId: Long,
    /** pending / running / waiting_user / completing / terminal */
    val status: String,
    @ColumnInfo(name = "abort_requested", defaultValue = "0") val abortRequested: Boolean = false,
    @ColumnInfo(name = "round_count", defaultValue = "0") val roundCount: Int = 0,
    val model: String,
    val endpoint: String,
    /** JSON：温度、max_tokens 等 */
    val params: String? = null,
    @ColumnInfo(name = "token_input", defaultValue = "0") val tokenInput: Long = 0,
    @ColumnInfo(name = "token_output", defaultValue = "0") val tokenOutput: Long = 0,
    @ColumnInfo(name = "no_progress_signature") val noProgressSignature: String? = null,
    @ColumnInfo(name = "checkpoint_seq") val checkpointSeq: Long? = null,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)
