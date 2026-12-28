package cn.jkp.qingji.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.llmStore by preferencesDataStore(name = "llm_settings")
private const val KEY_PREFIX = "llm_key_"
private val CURRENT_MODEL = longPreferencesKey("current_model_id")

// 旧版单厂商配置，只为一次性迁移而保留；迁移完成后删除。
private val LEGACY_PRESET = stringPreferencesKey("preset_id")
private val LEGACY_API_KEY = stringPreferencesKey("api_key_cipher")
private val LEGACY_TOOL_SUPPORT = stringPreferencesKey("tool_support")
private val LEGACY_LAST_ERROR = stringPreferencesKey("last_error")
private val LEGACY_LAST_TESTED = longPreferencesKey("last_tested_time")

/** 旧版设置快照：模型名、密钥密文、工具支持与上次测试结果。 */
data class LegacyLlmConfig(
    val presetId: String?,
    val apiKeyCipher: String?,
    val toolSupport: String?,
    val lastError: String?,
    val lastTestedTime: Long?,
)

/**
 * 密钥与当前模型的本机持久化。
 * 密钥按厂商分键（`llm_key_<provider_key>`）存 Keystore 密文，只写不读给界面，不进导出与日志。
 */
class LlmKeyStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: ApiKeyCipher = ApiKeyCipher(),
) {
    constructor(context: Context) : this(context.applicationContext.llmStore)

    val currentModelId: Flow<Long?> = dataStore.data.map { it[CURRENT_MODEL] }

    /** 已保存密钥的厂商 key 集合，用于入口与列表的状态。 */
    val configuredProviders: Flow<Set<String>> = dataStore.data.map { prefs ->
        prefs.asMap().entries.mapNotNull { (key, value) ->
            val stored = value as? String
            if (!key.name.startsWith(KEY_PREFIX) || stored.isNullOrBlank()) null
            else key.name.removePrefix(KEY_PREFIX)
        }.toSet()
    }

    suspend fun save(providerKey: String, apiKey: String) {
        val encrypted = cipher.encrypt(apiKey.trim())
        dataStore.edit { it[keyOf(providerKey)] = encrypted }
    }

    /** 只在发请求前解密，避免明文长期留在界面状态里。 */
    suspend fun apiKey(providerKey: String): String? = dataStore.data.first()[keyOf(providerKey)]
        ?.let { cipher.decrypt(it) }
        ?.takeIf { it.isNotBlank() }

    internal suspend fun restoreSelection(id: Long?) {
        dataStore.edit { if (id == null) it.remove(CURRENT_MODEL) else it[CURRENT_MODEL] = id }
    }

    suspend fun setCurrentModel(modelId: Long) {
        dataStore.edit { it[CURRENT_MODEL] = modelId }
    }

    /** 没有任何旧键时返回 null，表示不需要迁移。 */
    suspend fun readLegacy(): LegacyLlmConfig? {
        val prefs = dataStore.data.first()
        val present = prefs[LEGACY_PRESET] != null || prefs[LEGACY_API_KEY] != null ||
            prefs[LEGACY_TOOL_SUPPORT] != null || prefs[LEGACY_LAST_TESTED] != null
        if (!present) return null
        return LegacyLlmConfig(
            presetId = prefs[LEGACY_PRESET],
            apiKeyCipher = prefs[LEGACY_API_KEY],
            toolSupport = prefs[LEGACY_TOOL_SUPPORT],
            lastError = prefs[LEGACY_LAST_ERROR],
            lastTestedTime = prefs[LEGACY_LAST_TESTED],
        )
    }

    /** 密文直接搬家：同一个 Keystore 别名，重新加密没有意义。 */
    suspend fun adoptLegacyKey(providerKey: String, cipherText: String) {
        dataStore.edit { it[keyOf(providerKey)] = cipherText }
    }

    suspend fun clearLegacy() {
        dataStore.edit {
            it.remove(LEGACY_PRESET)
            it.remove(LEGACY_API_KEY)
            it.remove(LEGACY_TOOL_SUPPORT)
            it.remove(LEGACY_LAST_ERROR)
            it.remove(LEGACY_LAST_TESTED)
        }
    }

    private fun keyOf(providerKey: String) = stringPreferencesKey(KEY_PREFIX + providerKey)
}
