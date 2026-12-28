package cn.jkp.qingji.data.settings

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 发给接口的模型名与能力；`display_name` 为空时界面直接显示 `model_key`。 */
@Entity(
    tableName = "llm_model",
    indices = [Index(value = ["provider_id", "model_key"], unique = true, name = "uk_model_provider_key")],
)
data class LlmModelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "model_key") val modelKey: String,
    @ColumnInfo(name = "display_name") val displayName: String? = null,
    @ColumnInfo(name = "tool_support", defaultValue = ToolSupport.UNKNOWN) val toolSupport: String = ToolSupport.UNKNOWN,
    @ColumnInfo(name = "supports_vision") val supportsVision: Boolean? = null,
    @ColumnInfo(name = "max_context") val maxContext: Long? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)

/** `tools` 支持三态：M12 据此选多轮工具循环或单次归纳。 */
object ToolSupport {
    const val UNKNOWN = "unknown"
    const val FULL = "full"
    const val NONE = "none"
}
