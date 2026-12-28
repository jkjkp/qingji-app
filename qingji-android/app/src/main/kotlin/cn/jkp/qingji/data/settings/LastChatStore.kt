package cn.jkp.qingji.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val LAST_CHAT = stringPreferencesKey("last_chat_uuid")

/** 上次打开的会话，进入对话页时默认恢复；新建的空白会话不覆盖它。 */
class LastChatStore(context: Context) {
    private val store = context.applicationContext.settingsStore

    val id: Flow<String?> = store.data.map { preferences -> preferences[LAST_CHAT]?.takeIf { it.isNotEmpty() } }

    suspend fun set(id: String) {
        if (id.isEmpty()) return
        store.edit { it[LAST_CHAT] = id }
    }

    suspend fun clear() {
        store.edit { it.remove(LAST_CHAT) }
    }
}
