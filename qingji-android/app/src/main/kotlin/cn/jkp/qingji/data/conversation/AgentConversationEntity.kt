package cn.jkp.qingji.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 一次持续会话；清空时连同消息、提案、回合物理删除，不做软删除。 */
@Entity(
    tableName = "agent_conversation",
    indices = [
        Index(value = ["last_active_time"], name = "idx_agent_conversation_active", orders = [Index.Order.DESC]),
    ],
)
data class AgentConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String? = null,
    @ColumnInfo(name = "last_active_time") val lastActiveTime: Long,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)
