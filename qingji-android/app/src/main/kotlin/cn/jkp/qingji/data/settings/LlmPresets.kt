package cn.jkp.qingji.data.settings

/**
 * 内置厂商模板：厂商层给凭据、地址与协议，模型层只给模型 ID。
 * 地址与模型名来自厂商文档，集中在这里；换版本或加厂商不改网络层。
 */
data class LlmModelPreset(
    val modelKey: String,
    val displayName: String,
    val note: String,
)

data class LlmProviderPreset(
    val providerKey: String,
    val displayName: String,
    val baseUrl: String,
    val apiProtocol: String = LlmPresets.OPENAI_CHAT,
    /** DeepSeek：关闭思考模式。工具探测要强制调用，思考模式下会被拒绝。 */
    val disableThinking: Boolean = false,
    val models: List<LlmModelPreset>,
)

object LlmPresets {
    /** 本期只接 OpenAI 兼容的 Chat Completions；字段保留是为了以后接别的协议不改表。 */
    const val OPENAI_CHAT = "openai-chat"
    const val DEFAULT_MODEL_KEY = "deepseek-flash"

    /** `deepseek-chat` 与 `deepseek-reasoner` 已于 2026-07-24 弃用，不列。 */
    val DEEPSEEK = LlmProviderPreset(
        providerKey = "deepseek",
        displayName = "DeepSeek",
        baseUrl = "https://api.deepseek.com",
        disableThinking = true,
        models = listOf(
            LlmModelPreset("deepseek-flash", "DeepSeek V4.1 Flash", "速度优先 · 推荐"),
            LlmModelPreset("deepseek-v4-pro", "DeepSeek V4 Pro", "复杂推理"),
            LlmModelPreset("deepseek-v4-flash", "DeepSeek V4 Flash", "旧名，当前路由到 V4.1 Flash"),
        ),
    )

    val ALL = listOf(DEEPSEEK)

    fun byKey(key: String?): LlmProviderPreset? = ALL.firstOrNull { it.providerKey == key }

    /** 旧版把模型平铺成预设，`preset_id` 就是模型名；认不出的回落到默认模型。 */
    fun legacyModelKey(presetId: String?): String = when {
        presetId.isNullOrBlank() -> DEFAULT_MODEL_KEY
        DEEPSEEK.models.any { it.modelKey == presetId } -> presetId
        else -> DEFAULT_MODEL_KEY
    }

    /** 旧三态 `full` / `text-only` / `error` 映射到新模型的 `full` / `none` / `unknown`。 */
    fun legacyToolSupport(old: String?): String? = when (old) {
        ToolSupport.FULL -> ToolSupport.FULL
        "text-only" -> ToolSupport.NONE
        "error" -> ToolSupport.UNKNOWN
        else -> null
    }
}

internal fun LlmProviderPreset.toEntity(now: Long) = LlmProviderEntity(
    providerKey = providerKey, displayName = displayName, baseUrl = baseUrl,
    apiProtocol = apiProtocol, isBuiltin = true, createTime = now, updateTime = now,
)

internal fun LlmModelPreset.toEntity(providerId: Long, now: Long) = LlmModelEntity(
    providerId = providerId, modelKey = modelKey, displayName = displayName,
    createTime = now, updateTime = now,
)
