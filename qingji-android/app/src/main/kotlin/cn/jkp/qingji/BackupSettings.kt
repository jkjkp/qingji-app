package cn.jkp.qingji

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.jkp.qingji.data.conversation.session.lastSessionKey
import cn.jkp.qingji.data.settings.LlmKeyStore
import cn.jkp.qingji.data.settings.agentSettings
import cn.jkp.qingji.data.settings.aiKey
import cn.jkp.qingji.data.settings.confirmKey
import cn.jkp.qingji.data.settings.settingsStore
import cn.jkp.qingji.data.settings.reminderDefaultsKey
import cn.jkp.qingji.reminder.alertStore
import cn.jkp.qingji.reminder.defaultTime
import cn.jkp.qingji.ui.pack.DEFAULT_UI_PACK_ID
import kotlinx.coroutines.flow.first
import org.json.JSONObject

internal val themeKey = stringPreferencesKey("theme")
internal val uiStyleKey = stringPreferencesKey("ui_style")
private val scopeKey = stringPreferencesKey("heat_scope")

/** 仅读取允许导出的设置键，永远不枚举凭据存储。 */
internal suspend fun AppContainer.snapshotSettings(): JSONObject {
    val settings = appContext.settingsStore.data.first()
    val agent = appContext.agentSettings.data.first()
    return JSONObject()
        .put("last", settings[lastSessionKey])
        .put("reminderDefaults", settings[reminderDefaultsKey])
        .put("scope", settings[scopeKey] ?: "全部")
        .put("theme", settings[themeKey] ?: "跟随系统")
        .put("uiStyle", AppUiPacks.currentId(settings[uiStyleKey] ?: DEFAULT_UI_PACK_ID))
        .put("confirm", agent[confirmKey] ?: true)
        .put("ai", agent[aiKey] ?: true)
        .put("time", appContext.alertStore.data.first()[defaultTime] ?: "09:00")
        .put("model", LlmKeyStore(appContext).currentModelId.first())
}

internal suspend fun AppContainer.restoreSettings(data: JSONObject) {
    appContext.settingsStore.edit {
        it.remove(reminderDefaultsKey)
        if (data.has("reminderDefaults")) it[reminderDefaultsKey] = data.getString("reminderDefaults")
        it.remove(lastSessionKey)
        if (data.has("last")) it[lastSessionKey] = data.getString("last")
        it[scopeKey] = data.optString("scope", "全部")
        it[themeKey] = data.optString("theme", "跟随系统")
        it[uiStyleKey] = AppUiPacks.currentId(data.optString("uiStyle").ifBlank { DEFAULT_UI_PACK_ID })
    }
    appContext.agentSettings.edit {
        it[confirmKey] = data.optBoolean("confirm", true)
        it[aiKey] = data.optBoolean("ai", true)
    }
    appContext.alertStore.edit { it[defaultTime] = data.optString("time", "09:00") }
    LlmKeyStore(appContext).restoreSelection(if (data.has("model")) data.getLong("model") else null)
    taskSnapshots.presentation = null
    overviewCache.ideaCount = null
    overviewCache.heatCounts = emptyMap()
    overviewCache.ledgerTotals = null
    legacyBackfilled.set(false)
    repairedWidgets.clear()
}
