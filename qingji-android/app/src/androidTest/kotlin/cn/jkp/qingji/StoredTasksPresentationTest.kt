package cn.jkp.qingji

import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.ui.tasks.TaskSample
import cn.jkp.qingji.ui.tasks.TasksScreen
import cn.jkp.qingji.ui.tasks.TasksState
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class StoredTasksPresentationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun emptyListSwipesBetweenAdjacentTabsWithoutWrapping() {
        compose.setContent { QingjiTheme { TasksScreen(remember { TasksState(emptyList()) }) } }
        val list = compose.onNodeWithTag("todoList")
        list.performTouchInput { swipeRight() }
        compose.onNodeWithText("全部处理完了").assertIsDisplayed()
        list.performTouchInput { swipeLeft() }
        compose.onNodeWithText("没有逾期的事了").assertIsDisplayed()
        list.performTouchInput { swipeLeft() }
        compose.onNodeWithText("还没有完成的事").assertIsDisplayed()
        list.performTouchInput { swipeLeft() }
        compose.onNodeWithText("还没有完成的事").assertIsDisplayed()
        list.performTouchInput { swipeRight() }
        compose.onNodeWithText("没有逾期的事了").assertIsDisplayed()
        list.performTouchInput { swipeRight() }
        compose.onNodeWithText("全部处理完了").assertIsDisplayed()
    }

    @Test fun verticalSwipeScrollsTasksWithoutChangingTab() {
        val rows = (1L..60L).map { TaskSample(it, "任务$it", "今天", "") }
        compose.setContent { QingjiTheme { TasksScreen(remember { TasksState(rows) }) } }
        compose.onNodeWithText("任务1").assertIsDisplayed()
        val list = compose.onNodeWithTag("todoList")
        list.performTouchInput { swipeUp() }
        compose.onNodeWithText("任务1").assertIsNotDisplayed()
        list.performScrollToNode(hasText("任务60"))
        compose.onNodeWithText("任务60").assertIsDisplayed()
    }

    @Test fun rowsShowWithoutFilterChips() {
        val rows = listOf(TaskSample(1L, "第一项", "今天", ""), TaskSample(2L, "第二项", "今天", ""))
        compose.setContent { QingjiTheme { TasksScreen(state = remember { TasksState(emptyList()) }, tasks = rows) } }
        compose.onNodeWithText("第一项").assertExists()
        compose.onNodeWithText("第二项").assertExists()
        compose.onNodeWithText("全部").assertDoesNotExist()
    }

    @Test fun longPressShowsPopupWithoutMovingRowAndOutsideTapDismissesIt() {
        val rows = listOf(TaskSample(1L, "第一项", "今天", ""), TaskSample(2L, "第二项", "今天", ""))
        compose.setContent { QingjiTheme { TasksScreen(state = remember { TasksState(emptyList()) }, tasks = rows) } }
        val first = compose.onNodeWithText("第一项")
        val bounds = first.getBoundsInRoot()
        first.performTouchInput { longClick() }
        compose.onNode(isPopup()).assertIsDisplayed()
        compose.onNodeWithText("编辑").assertIsDisplayed()
        compose.onNodeWithText("删除").assertIsDisplayed()
        assertEquals(bounds, first.getBoundsInRoot())
        compose.onNodeWithContentDescription("编辑：第一项").assertExists()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithText("第二项").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("编辑：第一项").assertDoesNotExist()
        compose.onNodeWithContentDescription("编辑：第二项").assertExists()
        compose.onNodeWithTag("todoList").performTouchInput { click(bottomCenter) }
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithContentDescription("编辑：第二项").assertDoesNotExist()
    }

    @Test fun rowOpensEditorAndLongPressDeletesWithUndo() {
        var pageEdited: Long? = null
        val item = TaskSample(42L, "整理计划", "今天", "")
        compose.setContent {
            var rows by remember { mutableStateOf(listOf(item)) }
            QingjiTheme {
                TasksScreen(
                    state = remember { TasksState(emptyList()) }, tasks = rows,
                    onEditPage = { pageEdited = it.id },
                    onDelete = { deleted -> rows = rows.filterNot { it.id == deleted.id }; true },
                    onRestore = { restored -> rows = rows + restored; true },
                )
            }
        }
        compose.onNodeWithText("整理计划").performClick()
        compose.waitUntil(5000) { pageEdited == item.id }
        compose.onNodeWithContentDescription("编辑待办标题").assertDoesNotExist()
        pageEdited = null
        compose.onNodeWithText("整理计划").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("编辑：整理计划").performClick()
        compose.runOnIdle { check(pageEdited == item.id) }
        compose.onNodeWithText("整理计划").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("删除：整理计划").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        compose.onNodeWithText("撤销").performClick()
        compose.onNodeWithText("整理计划").assertExists()
    }

    @Test fun restoredScreenUsesSuppliedTasksAndActions() {
        var created = false
        val item = TaskSample(3_000_000_000L, "整理计划", "今天", "")
        compose.setContent {
            var rows by remember { mutableStateOf(listOf(item)) }
            QingjiTheme {
                TasksScreen(
                    state = remember { TasksState(emptyList()) }, tasks = rows,
                    onCreate = { created = true },
                    onUpdate = { updated -> rows = rows.map { if (it.id == updated.id) updated else it } },
                    onDelete = { deleted -> rows = rows.filterNot { it.id == deleted.id }; true },
                    onRestore = { restored -> rows = rows + restored; true },
                )
            }
        }
        compose.onNodeWithContentDescription("新建").performClick()
        compose.onNodeWithText("未设置截止时间").assertDoesNotExist()
        compose.runOnIdle { check(created) }
        compose.onNodeWithText("整理计划").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("删除：整理计划").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        compose.onNodeWithText("撤销").performClick()
        compose.onNodeWithText("整理计划").assertIsDisplayed()
        compose.onNodeWithContentDescription("完成：整理计划").performClick()
        compose.onNodeWithText("已完成").performClick()
        compose.onNodeWithText("整理计划").assertIsDisplayed()
    }

    @Test fun postponeActionClearsOverdueRowsAndSupportsUndo() {
        var postponed = false
        val initial = listOf(
            TaskSample(1L, "逾期一", "已逾期", "12/8 二"),
            TaskSample(2L, "逾期二", "已逾期", "12/9 三"),
            TaskSample(3L, "正常", "今天", "14:00"),
        )
        compose.setContent {
            var rows by remember { mutableStateOf(initial) }
            QingjiTheme {
                TasksScreen(
                    state = remember { TasksState(emptyList()) }, tasks = rows,
                    onPostpone = { postponed = true; rows = rows.filterNot { it.section == "已逾期" }; 2 },
                    onUndoPostponeAll = { rows = initial; true },
                )
            }
        }
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithText("已经过了截止时间，处理掉或推迟到今天").assertDoesNotExist()
        compose.onNodeWithText("共 2 项").assertIsDisplayed()
        compose.onNodeWithText("全部推迟到今天").performClick()
        compose.onNodeWithText("没有逾期的事了").assertIsDisplayed()
        compose.runOnIdle { check(postponed) }
        compose.onNodeWithText("撤销").performClick()
        compose.onNodeWithText("逾期一").assertIsDisplayed()
        compose.onNodeWithText("已完成").performClick()
        compose.onNodeWithText("最近完成的事，按完成时间倒序").assertDoesNotExist()
    }

    /** 仅 1 条逾期时不显示批量条，支持行内单项推迟菜单（含快捷日期与自选日期）及撤销。 */
    @Test fun singleOverduePostponeMenuCustomDateAndUndo() {
        val fixedToday = LocalDate.of(2026, 12, 13)
        val initial = listOf(TaskSample(1L, "交季度总结初稿", "已逾期", "12/12 六"))
        var pickedDate: LocalDate? = null
        compose.setContent {
            var rows by remember { mutableStateOf(initial) }
            QingjiTheme {
                TasksScreen(
                    state = remember { TasksState(emptyList()) },
                    tasks = rows,
                    today = fixedToday,
                    onPostpone = { 0 },
                    onPostponeOne = { task, date, _, _ ->
                        pickedDate = date
                        val before = rows
                        rows = rows.map { if (it.id == task.id) it.copy(section = "明天", time = "") else it }
                        val undo: suspend () -> Boolean = { rows = before; true }
                        undo
                    },
                )
            }
        }
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithText("全部推迟到今天").assertDoesNotExist()
        compose.onNodeWithContentDescription("推迟：交季度总结初稿").performClick()
        compose.onNodeWithText("明天").performClick()
        compose.runOnIdle { assertEquals(LocalDate.of(2026, 12, 14), pickedDate) }
        compose.onNodeWithText("没有逾期的事了").assertIsDisplayed()
        compose.onNodeWithText("撤销").performClick()
        compose.onNodeWithText("交季度总结初稿").assertIsDisplayed()

        compose.onNodeWithContentDescription("推迟：交季度总结初稿").performClick()
        compose.onNodeWithText("自选日期…").performClick()
        compose.onNodeWithText("推迟时间").assertIsDisplayed()
        compose.onNodeWithText("确定").performClick()
        compose.runOnIdle { assertEquals(fixedToday, pickedDate) }
    }

    /** 首次数据未到时三个标签都不渲染空态，避免切标签先闪一帧「全部处理完了」。 */
    @Test fun loadingHidesEmptyStatesUntilFirstEmission() {
        val loading = mutableStateOf(true)
        compose.setContent {
            QingjiTheme { TasksScreen(state = remember { TasksState(emptyList()) }, tasks = emptyList(), loading = loading.value) }
        }
        compose.onNodeWithText("全部处理完了").assertDoesNotExist()
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithText("没有逾期的事了").assertDoesNotExist()
        compose.onNodeWithText("已完成").performClick()
        compose.onNodeWithText("还没有完成的事").assertDoesNotExist()
        loading.value = false
        compose.waitForIdle()
        compose.onNodeWithText("还没有完成的事").assertIsDisplayed()
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithText("没有逾期的事了").assertIsDisplayed()
        compose.onNodeWithText("进行中").performClick()
        compose.onNodeWithText("全部处理完了").assertIsDisplayed()
    }
}
