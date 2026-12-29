package cn.jkp.qingji.data.idea

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "idea",
    indices = [Index(value = ["is_deleted", "occurred_time"], name = "idx_idea_active_time")],
)
data class IdeaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val content: String,
    /** 选填标题，保存前去首尾空白，空白存 NULL。 */
    val title: String? = null,
    @ColumnInfo(name = "occurred_time") val occurredTime: Long,
    @ColumnInfo(name = "is_deleted", defaultValue = "0") val isDeleted: Boolean = false,
    @ColumnInfo(name = "delete_time") val deleteTime: Long? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)
