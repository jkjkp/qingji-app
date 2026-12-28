package cn.jkp.qingji.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal val Context.settingsStore by preferencesDataStore(name = "settings")
private val HEAT_SCOPE = stringPreferencesKey("heat_scope")

/** 热力图统计口径（全部 / 待办 / 账目 / 想法）的本机持久化。 */
class HeatScopeStore(context: Context) {
    private val store = context.applicationContext.settingsStore
    val scope: Flow<String> = store.data.map { it[HEAT_SCOPE] ?: "全部" }
    suspend fun set(value: String) { store.edit { it[HEAT_SCOPE] = value } }
}
