package cn.jkp.qingji.data.idea

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "idea_tag_link",
    indices = [
        Index(value = ["idea_id", "tag_id"], unique = true, name = "uk_idea_tag_link"),
        Index(value = ["tag_id"], name = "idx_idea_tag_link_tag"),
    ],
)
data class IdeaTagLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "idea_id") val ideaId: Long,
    @ColumnInfo(name = "tag_id") val tagId: Long,
    @ColumnInfo(name = "is_deleted", defaultValue = "0") val isDeleted: Boolean = false,
    @ColumnInfo(name = "delete_time") val deleteTime: Long? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)
