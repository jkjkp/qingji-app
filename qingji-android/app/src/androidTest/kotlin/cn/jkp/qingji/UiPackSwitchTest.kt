package cn.jkp.qingji

import android.content.Context
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.ui.designsystem.primitives.QingjiCanvas
import cn.jkp.qingji.ui.pack.DEFAULT_UI_PACK_ID
import cn.jkp.qingji.ui.packs.dawn.DAWN_CLASSIC_UI_PACK_ID
import cn.jkp.qingji.ui.packs.subscriptions.SUBS_CLASSIC_UI_PACK_ID
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UiPackSwitchTest {
    @get:Rule val compose = createComposeRule()

    @Test fun switchStylesInAppearanceAndSettingsKeepsNavigationAndTasks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val container = AppContainer(context, databaseFactory = { db })
        var style by mutableStateOf(DEFAULT_UI_PACK_ID)
        var theme by mutableStateOf("深色")
        try {
            runBlocking { container.tasks.create("架构评审待办", "") }
            compose.setContent {
                val pack = AppUiPacks.resolve(style)
                val dark = theme == "深色"
                QingjiTheme(darkTheme = dark, spec = pack.themeSpec(dark), overrides = pack.componentOverrides) {
                    CompositionLocalProvider(LocalAppContainer provides container) {
                        QingjiScreen(
                            theme = theme,
                            onThemeChange = { theme = it },
                            uiStyle = style,
                            onUiStyleChange = { style = it },
                        )
                    }
                }
            }
            fun switchStyle(page: String, name: String, id: String) {
                // 预览标题也会显示当前风格名，只操作可点击的风格选项。
                val option = hasText(name) and hasClickAction()
                compose.onNodeWithTag(page).performScrollToNode(option)
                compose.onNode(option).performClick()
                compose.waitUntil(5_000) { style == id }
                compose.onNodeWithTag(page).assertExists()
                compose.onNodeWithTag("bottomNavigation").assertDoesNotExist()
                compose.onNode(option).assertIsSelected()
                assertEquals("深色", theme)
            }

            val inBar = hasAnyAncestor(hasTestTag("bottomNavigation"))
            fun checkTabsAndTask() {
                compose.onNode(inBar and hasText("我的")).assertExists()
                compose.onNode(inBar and hasText("对话")).assertExists()
                compose.onNode(inBar and hasText("待办")).performClick()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithText("架构评审待办").fetchSemanticsNodes().isNotEmpty()
                }
            }

            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("bottomNavigation").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("架构评审待办").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(inBar and hasText("我的")).performClick()
            compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("主题与风格"))
            compose.onNodeWithText("主题与风格").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("appearanceScreen").fetchSemanticsNodes().isNotEmpty()
            }
            switchStyle("appearanceScreen", "Dawn 极简", DAWN_CLASSIC_UI_PACK_ID)
            switchStyle("appearanceScreen", "暗夜珊瑚", SUBS_CLASSIC_UI_PACK_ID)
            compose.onNodeWithContentDescription("返回").performClick()
            checkTabsAndTask()

            compose.onNode(inBar and hasText("我的")).performClick()
            compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
            compose.onNodeWithText("设置").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("settingsList").fetchSemanticsNodes().isNotEmpty()
            }
            switchStyle("settingsList", "经典极简", DEFAULT_UI_PACK_ID)
            switchStyle("settingsList", "Dawn 极简", DAWN_CLASSIC_UI_PACK_ID)
            compose.onNodeWithContentDescription("返回").performClick()
            checkTabsAndTask()
        } finally {
            db.close()
        }
    }

    @Test fun darkCanvasProvidesLightOnBackgroundContentColorForAllPacks() {
        val observed = mutableListOf<Pair<Color, Color>>()
        compose.setContent {
            AppUiPacks.all.forEach { pack ->
                val spec = pack.themeSpec(darkTheme = true)
                QingjiTheme(darkTheme = true, spec = spec, overrides = pack.componentOverrides) {
                    QingjiCanvas {
                        observed += LocalContentColor.current to MaterialTheme.colorScheme.onBackground
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(AppUiPacks.all.size, observed.size)
        observed.forEach { (content, expected) ->
            assertEquals(expected, content)
            assertTrue("深色画布默认内容色应为高对比浅色，实际=$content", content.luminance() > 0.5f)
        }
    }
}
