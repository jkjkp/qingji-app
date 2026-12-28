package cn.jkp.qingji.data.settings

import androidx.room.withTransaction
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** 列表与入口要用的厂商状态：模型数量与是否已保存密钥。 */
data class ProviderStatus(val provider: LlmProviderEntity, val modelCount: Int, val hasKey: Boolean)

/** 厂商详情：厂商、模型清单与凭据状态一次读齐。 */
data class ProviderDetail(
    val provider: LlmProviderEntity,
    val models: List<LlmModelEntity>,
    val hasKey: Boolean,
)

/** 当前选择：对话页与回合都从这里取模型（回合开始时快照进 `agent_turn`）。 */
data class CurrentSelection(val provider: LlmProviderEntity, val model: LlmModelEntity)

/**
 * LLM 配置的读写入口。
 * 首次打开时把代码里的预设落库（之后以数据库为准），并把旧版单厂商配置一次性搬进来。
 */
class LlmRepository(
    private val db: QingjiDatabase,
    private val keys: LlmKeyStore,
    private val time: TimeProvider = SystemTimeProvider,
) {
    private val dao = db.llmConfig()

    fun observeProviders(): Flow<List<ProviderStatus>> =
        combine(dao.observeProviders(), keys.configuredProviders) { summaries, configured ->
            summaries.map {
                ProviderStatus(it.provider, it.modelCount, it.provider.providerKey in configured)
            }
        }

    fun observeProviderDetail(id: Long): Flow<ProviderDetail?> =
        combine(dao.observeProvider(id), dao.observeModels(id), keys.configuredProviders) { provider, models, configured ->
            provider?.let { ProviderDetail(it, models, it.providerKey in configured) }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeCurrent(): Flow<CurrentSelection?> = keys.currentModelId.flatMapLatest { id ->
        if (id == null) flowOf(null)
        else dao.observeModel(id).flatMapLatest { model ->
            if (model == null) flowOf(null)
            else dao.observeProvider(model.providerId).map { provider ->
                provider?.let { CurrentSelection(it, model) }
            }
        }
    }

    val configuredProviders: Flow<Set<String>> = keys.configuredProviders

    /** 可重复调用：预设与当前模型都只在缺失时补齐，旧键迁移只跑一次。 */
    suspend fun ensureReady() = withContext(Dispatchers.IO) {
        val now = time.nowMillis()
        db.withTransaction {
            LlmPresets.ALL.forEach { preset ->
                val providerId = dao.findProvider(preset.providerKey)?.id
                    ?: dao.insertProvider(preset.toEntity(now)).takeIf { it > 0 }
                    ?: requireNotNull(dao.findProvider(preset.providerKey)).id
                preset.models.forEach { model ->
                    if (dao.findModel(providerId, model.modelKey) == null) {
                        dao.insertModel(model.toEntity(providerId, now))
                    }
                }
            }
        }
        keys.readLegacy()?.let {
            migrateLegacy(it, now)
            keys.clearLegacy()
        }
        ensureCurrentModel()
    }

    suspend fun selectModel(modelId: Long) = keys.setCurrentModel(modelId)

    suspend fun saveKey(providerKey: String, apiKey: String) = keys.save(providerKey, apiKey)

    suspend fun apiKey(providerKey: String): String? = keys.apiKey(providerKey)

    /** 厂商连通结果：成功写 `ok`，失败同时留下错误文案供界面直接展示。 */
    suspend fun recordConnectivity(providerId: Long, error: String?) = withContext(Dispatchers.IO) {
        dao.updateProviderTest(
            providerId, time.nowMillis(),
            if (error == null) LlmTestResult.OK else LlmTestResult.FAILED, error,
        )
    }

    suspend fun recordToolSupport(modelId: Long, support: String) = withContext(Dispatchers.IO) {
        dao.updateToolSupport(modelId, support, time.nowMillis())
    }

    /** 返回 false 表示该模型名已存在，界面据此提示而不新增重复行。 */
    suspend fun addModel(providerId: Long, rawModelKey: String): Boolean = withContext(Dispatchers.IO) {
        val modelKey = rawModelKey.trim()
        require(modelKey.isNotEmpty()) { "模型 ID 不能为空" }
        if (dao.findModel(providerId, modelKey) != null) return@withContext false
        val now = time.nowMillis()
        dao.insertModel(
            LlmModelEntity(
                providerId = providerId, modelKey = modelKey,
                createTime = now, updateTime = now,
            ),
        )
        true
    }

    private suspend fun migrateLegacy(legacy: LegacyLlmConfig, now: Long) {
        val preset = LlmPresets.DEEPSEEK
        val providerId = dao.findProvider(preset.providerKey)?.id ?: return
        val modelKey = LlmPresets.legacyModelKey(legacy.presetId)
        val support = LlmPresets.legacyToolSupport(legacy.toolSupport)
        val failed = !legacy.lastError.isNullOrBlank()

        val modelId = db.withTransaction {
            val model = dao.findModel(providerId, modelKey) ?: return@withTransaction null
            if (support != null && support != model.toolSupport) {
                dao.updateToolSupport(model.id, support, now)
            }
            if (legacy.lastTestedTime != null || failed) {
                dao.updateProviderTest(
                    providerId, legacy.lastTestedTime ?: now,
                    if (failed) LlmTestResult.FAILED else LlmTestResult.OK,
                    legacy.lastError?.takeIf { it.isNotBlank() },
                )
            }
            model.id
        }
        // 密文与旧版同一个 Keystore 别名，直接搬家，用户不必重填。
        legacy.apiKeyCipher?.takeIf { it.isNotBlank() }?.let { keys.adoptLegacyKey(preset.providerKey, it) }
        modelId?.let { keys.setCurrentModel(it) }
    }

    /** 当前模型缺失或指向已不存在的行时，回落到默认模型。 */
    private suspend fun ensureCurrentModel() {
        val current = keys.currentModelId.first()
        if (current != null && dao.findModelById(current) != null) return
        val preset = LlmPresets.DEEPSEEK
        val providerId = dao.findProvider(preset.providerKey)?.id ?: return
        dao.findModel(providerId, LlmPresets.DEFAULT_MODEL_KEY)?.let { keys.setCurrentModel(it.id) }
    }
}
