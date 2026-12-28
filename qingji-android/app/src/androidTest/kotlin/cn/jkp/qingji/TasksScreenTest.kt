package cn.jkp.qingji

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.runtime.remember
import cn.jkp.qingji.ui.tasks.TasksScreen
import cn.jkp.qingji.ui.tasks.TasksState
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Before
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 2026-12-10 原型 todo-final：三状态标签 + A 版时间分段。 */
@RunWith(AndroidJUnit4::class)
class TasksScreenTest {
    @get:Rule val compose = createComposeRule()
    private var searchClicks = 0

    @Before fun setUp() {
        compose.setContent { QingjiTheme { TasksScreen(remember { TasksState() }, onOpenSearch = { searchClicks++ }) } }
    }

    @Test fun completionMovesTasksToTheDoneTab() {
        compose.onNodeWithContentDescription("完成：整理轻记页面设计").performClick()
        compose.onNodeWithText("整理轻记页面设计").assertDoesNotExist()
        compose.onNodeWithText("已完成").performClick()
        compose.onNodeWithText("整理轻记页面设计").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消完成：整理轻记页面设计").performClick()
        compose.onNodeWithText("进行中").performClick()
        compose.onNodeWithText("整理轻记页面设计").assertIsDisplayed()
    }

    @Test fun swipeOnTaskRowsChangesTabsAndKeepsTapNavigationInSync() {
        compose.onNodeWithText("整理轻记页面设计").performTouchInput { swipeLeft() }
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithText("交季度总结初稿").assertIsDisplayed().performTouchInput { swipeLeft() }
        compose.onNodeWithText("给绿植浇水").assertIsDisplayed().performTouchInput { swipeRight() }
        compose.onNodeWithText("交季度总结初稿").assertIsDisplayed()
        compose.onNodeWithText("进行中").performClick()
        compose.onNodeWithText("整理轻记页面设计").assertIsDisplayed()
        compose.onNodeWithContentDescription("删除：整理轻记页面设计").assertDoesNotExist()
    }

    @Test fun overdueLivesOnItsOwnTab() {
        compose.onNodeWithText("交季度总结初稿").assertDoesNotExist()
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithText("交季度总结初稿").assertIsDisplayed()
    }

    @Test fun sectionsCollapseAndExpand() {
        compose.onNodeWithText("给妈妈打电话").assertIsDisplayed()
        compose.onNodeWithText("明天").performClick()
        compose.onNodeWithText("给妈妈打电话").assertDoesNotExist()
        compose.onNodeWithText("明天").performClick()
        compose.onNodeWithText("给妈妈打电话").assertIsDisplayed()
    }

    @Test fun repeatedSlotsAreVisibleImmediately() {
        compose.onNodeWithContentDescription("逐个勾选：记得喝水").performClick()
        listOf("08:00", "13:00", "20:00").forEach { time ->
            compose.onNodeWithContentDescription("记得喝水 $time").assertIsDisplayed()
        }
    }

    @Test fun searchIconOpensGlobalSearchWithoutInlineField() {
        assertEquals(0, searchClicks)
        compose.onNodeWithContentDescription("搜索待办").performClick()
        assertEquals(1, searchClicks)
        // 页内不再展开搜索输入框，列表保持完整。
        compose.onNodeWithText("整理轻记页面设计").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("关闭搜索").assertCountEquals(0)
    }

    @Test fun swipeRightNoLongerOpensViewDrawer() {
        compose.onRoot().performTouchInput {
            swipe(
                start = Offset(1f, 100f),
                end = Offset(width - 1f, 100f),
                durationMillis = 300,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("待办视图").assertIsNotDisplayed()
    }

    @Test fun titleNoLongerOpensViewDrawer() {
        compose.onNodeWithText("待办").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("待办视图").assertIsNotDisplayed()
    }
}
