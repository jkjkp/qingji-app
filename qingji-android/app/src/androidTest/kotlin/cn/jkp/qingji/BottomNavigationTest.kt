package cn.jkp.qingji

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 底栏只属于待办 / 我的 / 对话根标签页；任何子页都应让出底部空间，返回根页恢复。 */
@RunWith(AndroidJUnit4::class)
class BottomNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun assertBarVisible() = compose.onNodeWithTag("bottomNavigation").assertExists()
    private fun assertBarHidden() = compose.onNodeWithTag("bottomNavigation").assertDoesNotExist()

    @Test fun settingsAndProviderHideBottomBarAndRecreationKeepsItHidden() {
        assertBarVisible()
        compose.onNodeWithText("我的").performClick()
        assertBarVisible()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").assertExists()
        assertBarHidden()
        // 进程/Activity 重建后仍停在子页，底栏也不能闪回。
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("settingsList").assertExists()
        assertBarHidden()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("AI 模型"))
        compose.onNodeWithText("AI 模型").performClick()
        compose.onNodeWithTag("llmProviders").assertExists()
        assertBarHidden()
        compose.onNodeWithTag("llmProviders").performScrollToNode(hasText("DeepSeek"))
        compose.onNodeWithText("DeepSeek").performClick()
        compose.onNodeWithTag("llmProviderDetail").assertExists()
        assertBarHidden()
        compose.onNodeWithText("‹ 返回").assertDoesNotExist()
        compose.onNodeWithText("返回").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").assertHasClickAction()
            .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp).performClick()
        compose.onNodeWithTag("llmProviders").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("settingsList").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").assertExists()
        assertBarVisible()
    }

    @Test fun mineBillingStatsIdeaSearchSubpagesHideBottomBar() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("账单"))
        compose.onNodeWithText("账单").performClick()
        compose.onNodeWithContentDescription("新增账目").assertExists()
        assertBarHidden()
        // 账单 → 统计仍是二级页，不恢复底栏。
        compose.onNodeWithContentDescription("统计").performClick()
        compose.onNodeWithText("统计").assertExists()
        compose.onNodeWithText("‹ 账单").assertDoesNotExist()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("新增账目").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").assertExists()
        assertBarVisible()

        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("想法"))
        compose.onNodeWithText("想法").performClick()
        compose.onNodeWithContentDescription("新增想法").assertExists()
        assertBarHidden()
        // 想法 → 编辑态仍隐藏，返回（原「取消编辑」已移除，返回与其等价）回到想法子页也不显示。
        compose.onNodeWithContentDescription("新增想法").performClick()
        compose.onNodeWithText("保存").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("新增想法").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").assertExists()
        assertBarVisible()

        compose.onNodeWithContentDescription("搜索记录").performClick()
        compose.onNodeWithText("快捷查找").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").assertExists()
        assertBarVisible()
    }

    @Test fun taskAndIdeaSearchEntriesLockKindAndReturn() {
        // 待办入口只显示状态和截止日期，默认不列记录。
        compose.onNodeWithContentDescription("搜索待办").performClick()
        compose.onNodeWithTag("searchInput").assertExists()
        compose.onNodeWithText("搜索待办标题或备注").assertExists()
        compose.onNodeWithText("按状态查找").assertExists()
        compose.onNodeWithText("截止日期").assertExists()
        compose.onNodeWithText("多选").assertDoesNotExist()
        compose.onNodeWithContentDescription("搜索待办").assertDoesNotExist()
        compose.onAllNodesWithText("账目").assertCountEquals(0)
        compose.onAllNodesWithText("全部").assertCountEquals(0)
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("进行中").assertExists()
        assertBarVisible()

        // 想法入口只显示标签和时间筛选。
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("想法"))
        compose.onNodeWithText("想法").performClick()
        compose.onNodeWithContentDescription("搜索想法").performClick()
        compose.onNodeWithTag("searchInput").assertExists()
        compose.onNodeWithText("搜索想法标题、内容或标签").assertExists()
        compose.onNodeWithText("标签").assertExists()
        compose.onNodeWithText("时间").assertExists()
        compose.onNodeWithContentDescription("搜索想法").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("返回").assertCountEquals(1)
        compose.onAllNodesWithText("全部").assertCountEquals(0)
        compose.onAllNodesWithText("状态").assertCountEquals(0)
        compose.onAllNodesWithText("收支").assertCountEquals(0)
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("新增想法").assertExists()
    }

    @Test fun systemBackClosesOnlyIdeaSearch() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("想法"))
        compose.onNodeWithText("想法").performClick()
        compose.onNodeWithContentDescription("搜索想法").performClick()
        compose.onNodeWithTag("searchInput").assertExists()
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        pressBack()
        compose.onNodeWithTag("searchInput").assertDoesNotExist()
        compose.onNodeWithContentDescription("新增想法").assertExists()
        assertBarHidden()
        pressBack()
        compose.onNodeWithTag("mineOverview").assertExists()
    }

    @Test fun settingsCategoryAndTagPagesHideBottomBar() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("记账类别管理"))
        compose.onNodeWithText("记账类别管理").performClick()
        compose.onNodeWithText("记账类别").assertExists()
        // 类别管理只保留 MineHost 的一条顶栏，不叠「账单」顶栏与统计入口。
        compose.onAllNodesWithText("账单").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("统计").assertCountEquals(0)
        assertBarHidden()
        pressBack()
        compose.onNodeWithTag("settingsList").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").assertExists()
        assertBarVisible()

        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("设置"))
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithTag("settingsList").performScrollToNode(hasText("想法标签管理"))
        compose.onNodeWithText("想法标签管理").performClick()
        compose.onNodeWithText("想法标签").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("settingsList").assertExists()
        assertBarHidden()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("mineOverview").assertExists()
        assertBarVisible()
    }

    @Test fun chatHistoryHidesBottomBarAndBackRestoresIt() {
        compose.onNodeWithText("对话").performClick()
        assertBarVisible()
        compose.onNodeWithContentDescription("选择对话").performClick()
        compose.onNodeWithText("对话历史").assertIsDisplayed()
        assertBarHidden()
        compose.onNodeWithText("‹").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        assertBarVisible()
        compose.onNodeWithContentDescription("选择对话").performClick()
        compose.onNodeWithText("对话历史").assertIsDisplayed()
        pressBack()
        compose.onNodeWithContentDescription("选择对话").assertIsDisplayed()
        assertBarVisible()
    }
}
