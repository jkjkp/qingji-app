package cn.jkp.qingji

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.ui.tasks.StoredTasksScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

/** D6：页面依赖统一由 LocalAppContainer 注入；用内存库容器替换整棵页面树验证隔离链路。 */
class LocalContainerInjectionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun storedTasksScreenUsesInjectedContainer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val container = AppContainer(context, databaseFactory = { db })
        try {
            runBlocking { container.tasks.create("隔离容器待办", "") }
            compose.setContent {
                QingjiTheme {
                    CompositionLocalProvider(LocalAppContainer provides container) {
                        StoredTasksScreen()
                    }
                }
            }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("隔离容器待办").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("隔离容器待办").assertExists()
        } finally {
            db.close()
        }
    }
}
