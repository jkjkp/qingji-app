package cn.jkp.qingji

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.core.view.WindowCompat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.settings.HeatScopeStore
import cn.jkp.qingji.data.settings.settingsStore
import androidx.datastore.preferences.core.edit
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse

@RunWith(AndroidJUnit4::class)
class MineScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun waitForProviders() {
        // 首帧只有标题和说明，等待 Room 首次发出服务商列表，再按原条件滚动定位。
        compose.waitUntil(6000) {
            compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("llmProviders")))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun llmSettingsOpenProviderListAndDetail() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("AI 模型"))
        compose.onNodeWithText("AI 模型").performClick()
        // 列表页：内置 DeepSeek 厂商卡片。
        waitForProviders()
        compose.onNodeWithTag("llmProviders").performScrollToNode(hasText("DeepSeek"))
        compose.onNodeWithText("DeepSeek").performClick()
        // 详情四段；不点「测试连接」，避免用设备上已保存的密钥发真实请求。
        compose.onNodeWithTag("llmProviderDetail").performScrollToNode(hasText("服务商"))
        compose.onNodeWithText("服务商").assertExists()
        compose.onNodeWithTag("llmProviderDetail").performScrollToNode(hasTestTag("llmKeyAction"))
        // 详情页先渲染禁用按钮，等 Room 返回服务商后再点击。
        compose.waitUntil(6000) {
            compose.onAllNodes(hasTestTag("llmKeyAction") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("llmKeyAction").assertIsEnabled().performClick()
        compose.onNodeWithText("保存密钥").assertIsNotEnabled()
        compose.onNodeWithTag("llmApiKeyInput").assert(
            SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Password)
        ).performTextInput("placeholder")
        compose.onNodeWithText("保存密钥").assertIsEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("llmKeyAction").performClick()
        compose.onNodeWithText("保存密钥").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("llmProviderDetail").performScrollToNode(hasText("测试连接"))
        compose.onNodeWithText("测试连接").assertExists()
        // 返回：先回模型服务列表，再回设置页。
        compose.onNodeWithContentDescription("返回").performClick()
        waitForProviders()
        compose.onNodeWithText("DeepSeek").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("AI 模型").assertExists()
    }

    @Test fun ledgerEditorReturnsToListBeforeOverview() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("账单"))
        compose.onNodeWithText("账单").performClick()
        compose.onNodeWithContentDescription("新增账目").performClick()
        compose.onNodeWithText("金额（元）").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("新增账目").assertExists()
        compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("新增账目").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("金额（元）").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("新增账目").assertExists()
        compose.onNodeWithContentDescription("新增账目").performClick()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithContentDescription("新增账目").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertExists()
    }

    @Test fun overviewHasNoDayRecordEntryAndSearchWorks() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithContentDescription("前一天").assertDoesNotExist()
        compose.onAllNodesWithText("查看 ›", substring = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("搜索记录").performClick()
        compose.onNodeWithText("快捷查找").assertIsDisplayed()
        compose.onNodeWithTag("searchInput").performTextInput("找不到的词")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("没有找到相关记录").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("没有找到相关记录").assertIsDisplayed()
        compose.onNodeWithText("去掉时间条件").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertIsDisplayed()
    }

    @Test fun tappingHeatmapCellOpensDayActivity() {
        compose.onNodeWithText("我的").performClick()
        val today = LocalDate.now()
        val trailingPx = with(compose.density) { 32.dp.toPx() }
        val bounds = compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true)
            .fetchSemanticsNode().boundsInRoot
        val stepPx = bounds.height / 7f
        // 画布默认滚到最右：最后一列贴视口右缘，右侧只剩 32dp 空白，用根坐标注入点击。
        val x = bounds.right - trailingPx - stepPx / 2f
        val y = bounds.top + (today.dayOfWeek.value - 1) * stepPx + stepPx / 2f
        compose.onRoot().performTouchInput { click(Offset(x, y)) }
        compose.onNodeWithTag("dayActivity").assertExists()
        compose.onNodeWithText(today.format(DateTimeFormatter.ofPattern("M月d日"))).assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertIsDisplayed()
    }

    @Test fun searchFilterDoesNotRefocusInput() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithContentDescription("搜索记录").performClick()
        compose.onNodeWithTag("searchInput").performClick().assertIsFocused()
        // 选完筛选后输入框不再被弹层还回焦点，键盘保持收起；点输入框才重新聚焦。
        compose.onNodeWithContentDescription("时间").performClick()
        compose.onNodeWithText("今天").performClick()
        compose.onNodeWithContentDescription("今天，已选中，可移除").assertExists()
        compose.onNodeWithTag("searchInput").assertIsNotFocused()
        compose.onNodeWithTag("searchInput").performClick().assertIsFocused()
    }

    @Test fun exportWarnsBeforeOpeningDocumentPicker() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("导出备份"))
        compose.onNodeWithText("导出备份").performClick()
        compose.onNodeWithText("文件里是全部账单、待办和想法", substring = true).assertIsDisplayed()
        compose.onNodeWithText("不含 API 密钥", substring = true).assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("导出明文备份？").assertDoesNotExist()
    }

    @Test fun themeScopeNavigationAndRecreation() {
        val store = compose.activity.applicationContext.settingsStore
        val original = runBlocking { store.data.first()[themeKey] }
        try {
            changeThemeAndScope()
        } finally {
            runBlocking { store.edit { if (original == null) it.remove(themeKey) else it[themeKey] = original } }
        }
    }

    private fun changeThemeAndScope() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("深色"))
        compose.onNodeWithText("深色").performClick()
        compose.waitUntil(5_000) {
            runBlocking { compose.activity.applicationContext.settingsStore.data.first()[themeKey] == "深色" }
        }
        compose.runOnIdle {
            val window = compose.activity.window
            assertFalse(WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars)
        }
        // AI 分节把统计口径推到屏幕外，按列表滚动后再点。
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("想法"))
        compose.onNodeWithText("想法").performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertIsDisplayed()
        compose.onNodeWithText("对话").performClick()
        compose.onNodeWithText("我的").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("想法"))
        compose.onNodeWithText("想法").assertIsSelected()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("深色"))
        compose.onNodeWithText("深色").assertIsSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("账单"))
        compose.onNodeWithText("账单").performClick()
        compose.onNodeWithContentDescription("新增账目").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("想法"))
        compose.onNodeWithText("想法").performClick()
        compose.onNodeWithContentDescription("新增想法").assertExists()
        compose.onNodeWithContentDescription("搜索想法").assertExists()
        // 还原默认口径，避免测试残留把设备热力图留在“想法”。
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("全部"))
        compose.onNodeWithText("全部").performClick()
        compose.waitUntil(5_000) {
            runBlocking { HeatScopeStore(compose.activity.applicationContext).scope.first() == "全部" }
        }
        compose.onNodeWithText("全部").assertIsSelected()
    }
}
