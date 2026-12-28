package cn.jkp.qingji.data.activity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 一次用户操作（增 / 改 / 删），热力图按 [localDate] 聚合计数；[source] 为 AI 模块预留。 */
@Entity(
    tableName = "activity_event",
    indices = [
        Index(value = ["local_date", "kind"], name = "idx_activity_date_kind"),
        // 撤销删除按 (kind, entity_id, action) 取最近一条，并覆盖 id 以直接取 MAX(id)。
        Index(value = ["kind", "entity_id", "action", "id"], name = "idx_activity_entity_action"),
    ],
)
data class ActivityEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val action: String,
    @ColumnInfo(name = "entity_id") val entityId: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "occurred_time") val occurredTime: Long,
    @ColumnInfo(defaultValue = "user") val source: String = ActivitySource.USER,
    val snapshot: String? = null,
)

object ActivityAction {
    const val CREATE = "create"
    const val UPDATE = "update"
    const val DELETE = "delete"
}

object ActivitySource {
    const val USER = "user"
}
