package cn.jkp.qingji.data.settings

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class ProviderSummary(
    @Embedded val provider: LlmProviderEntity,
    @ColumnInfo(name = "model_count") val modelCount: Int,
)

@Dao
interface LlmConfigDao {
    @Query(
        "SELECT p.*, (SELECT COUNT(*) FROM llm_model m WHERE m.provider_id = p.id) AS model_count " +
            "FROM llm_provider p ORDER BY p.is_builtin DESC, p.id",
    )
    fun observeProviders(): Flow<List<ProviderSummary>>

    @Query("SELECT * FROM llm_provider WHERE provider_key = :providerKey")
    fun findProvider(providerKey: String): LlmProviderEntity?

    @Query("SELECT * FROM llm_provider WHERE id = :id")
    fun observeProvider(id: Long): Flow<LlmProviderEntity?>

    /** 预置数据重复落库时由唯一索引忽略，调用方随后重查以拿到 id。 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertProvider(provider: LlmProviderEntity): Long

    @Query("SELECT * FROM llm_model WHERE provider_id = :providerId AND model_key = :modelKey")
    fun findModel(providerId: Long, modelKey: String): LlmModelEntity?

    @Query("SELECT * FROM llm_model WHERE id = :id")
    fun findModelById(id: Long): LlmModelEntity?

    @Query("SELECT * FROM llm_model WHERE id = :id")
    fun observeModel(id: Long): Flow<LlmModelEntity?>

    @Query("SELECT * FROM llm_model WHERE provider_id = :providerId ORDER BY id")
    fun observeModels(providerId: Long): Flow<List<LlmModelEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertModel(model: LlmModelEntity): Long

    @Query(
        "UPDATE llm_provider SET last_test_time = :time, last_test_result = :result, " +
            "last_test_error = :error, update_time = :time WHERE id = :id",
    )
    fun updateProviderTest(id: Long, time: Long, result: String, error: String?)

    @Query("UPDATE llm_model SET tool_support = :support, update_time = :time WHERE id = :id")
    fun updateToolSupport(id: Long, support: String, time: Long)
}
