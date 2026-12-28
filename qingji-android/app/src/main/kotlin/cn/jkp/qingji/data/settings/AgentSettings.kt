package cn.jkp.qingji.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

internal val Context.agentSettings by preferencesDataStore("agent_settings")
internal val confirmKey = booleanPreferencesKey("always_confirm")
internal val aiKey = booleanPreferencesKey("ai_enabled")
internal val Context.aiEnabled get() = agentSettings.data.map { it[aiKey] ?: true }
