package cn.jkp.qingji.data.settings

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 厂商层只放凭据、地址与协议；模型名与能力在 [LlmModelEntity]（见 Agent 设计需求 4.11）。 */
@Entity(
    tableName = "llm_provider",
    indices = [Index(value = ["provider_key"], unique = true, name = "uk_provider_key")],
)
data class LlmProviderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 进请求、历史与凭据引用，创建后不改；改名只改 [displayName]。 */
    @ColumnInfo(name = "provider_key") val providerKey: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    /** 不含结尾斜杠，请求统一拼 `/chat/completions`。 */
    @ColumnInfo(name = "base_url") val baseUrl: String,
    @ColumnInfo(name = "api_protocol") val apiProtocol: String,
    @ColumnInfo(name = "is_builtin", defaultValue = "0") val isBuiltin: Boolean = false,
    @ColumnInfo(name = "last_test_time") val lastTestTime: Long? = null,
    @ColumnInfo(name = "last_test_result") val lastTestResult: String? = null,
    @ColumnInfo(name = "last_test_error") val lastTestError: String? = null,
    @ColumnInfo(name = "create_time") val createTime: Long,
    @ColumnInfo(name = "update_time") val updateTime: Long,
)

/** 厂商级只记连通结果；工具调用能力在模型上，见 [ToolSupport]。 */
object LlmTestResult {
    const val OK = "ok"
    const val FAILED = "failed"
}
