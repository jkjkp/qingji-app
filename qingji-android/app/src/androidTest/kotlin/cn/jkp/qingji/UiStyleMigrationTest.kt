package cn.jkp.qingji

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.settings.settingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class UiStyleMigrationTest {
    @Test fun oldPreferencesExportAndPersistTheMatchingStyleWithoutChangingTheme() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = context.settingsStore
        val container = AppContainer(context)
        val original = runBlocking { store.data.first() }
        try {
            for ((old, current) in mapOf("dawn" to "dawn_classic", "subs_dashboard" to "subs_classic")) {
                runBlocking {
                    store.edit { it[uiStyleKey] = old }
                    // 即使首页尚未打开，导出也不应继续传播已移除的风格。
                    assertEquals(current, container.snapshotSettings().getString("uiStyle"))
                }
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    val migrated = runBlocking {
                        withTimeout(10_000) { store.data.first { it[uiStyleKey] == current } }
                    }
                    assertEquals(original[themeKey], migrated[themeKey])
                    scenario.recreate()
                    assertEquals(current, runBlocking { store.data.first()[uiStyleKey] })
                }
            }
        } finally {
            runBlocking {
                store.edit { prefs ->
                    val style = original[uiStyleKey]
                    if (style == null) prefs.remove(uiStyleKey) else prefs[uiStyleKey] = style
                }
            }
        }
    }
}
