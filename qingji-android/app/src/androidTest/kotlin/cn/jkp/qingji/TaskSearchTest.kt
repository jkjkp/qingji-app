package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.pressBack
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.ui.components.deletion.DeleteNotices
import cn.jkp.qingji.ui.components.deletion.LocalFeedbackHosted
import cn.jkp.qingji.ui.search.SearchScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.After
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class TaskSearchTest : KeyboardTouchFixture() {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val now = LocalDateTime.parse("2026-12-20T10:00").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val app = AppContainer(context, TimeProvider { now }, databaseFactory = { db })
    private val restore = StateRestorationTester(compose)

    @After fun close() = db.close()

    private fun seed(title: String, due: String? = null, time: String? = null, note: String? = null, done: Boolean = false) {
        db.tasks().insert(TaskEntity(title = title, dueDate = due, dueTime = time, note = note,
            completedTime = if (done) now else null, createTime = now, updateTime = now))
    }

    private fun show(scale: Float = 1f, width: Int = 840, height: Int = 1000, dark: Boolean = false) {
        restore.setContent {
            QingjiTheme(darkTheme = dark) {
                CompositionLocalProvider(
                    LocalAppContainer provides app,
                    LocalFeedbackHosted provides true,
                    LocalDensity provides Density(LocalDensity.current.density, scale),
                ) {
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.safeDrawingPadding().imePadding()
                            .wrapContentSize(androidx.compose.ui.Alignment.TopStart).widthIn(max = width.dp).heightIn(max = height.dp)) {
                            SearchScreen(initialKind = SearchKind.TODO, locked = true,
                                detailHost = { target, close -> RecordDetailHost(target, onClose = close, manual = true) })
                            DeleteNotices()
                        }
                    }
                }
            }
        }
    }

    private fun waitText(label: String) {
        compose.waitUntil(8000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun option(label: String) = compose.onNode(hasText(label) and hasClickAction() and
        hasAnyAncestor(isDialog())).performScrollTo().performClick()

    @Test fun initialAndKeywordAndClear() {
        seed("准备会议材料", "2026-12-20", "15:00")
        seed("整理反馈", "2026-12-19", note = "查看会议记录")
        seed("预订会议室", done = true)
        show()
        text("准备会议材料").assertDoesNotExist()
        text("按状态查找").assertIsDisplayed()
        compose.onNodeWithTag("searchInput").performTextInput("会议")
        waitText("找到 3 条待办")
        text("多选").assertDoesNotExist()
        text("待办").assertDoesNotExist()
        text("准备会议材料").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        text("今天 15:00").assertExists()
        text("查看会议记录").assertExists()
        text("已逾期").assertExists()
        text("已完成").assertExists()
        compose.onNodeWithContentDescription("清空关键词").performClick()
        waitText("快捷查找")
        compose.onNodeWithTag("taskResults").assertDoesNotExist()
    }

    @Test fun keyboardAllowsDirectShortcutAndResultTaps() {
        seed("订车票")
        show()
        val input = compose.onNodeWithTag("searchInput")
        input.ime(true)
        touch(text("进行中").point())
        input.ime(false)
        waitText("订车票")
        touch(input.point())
        input.ime(true)
        input.performTextInput("车票")
        touch(action("清空关键词").point())
        input.ime(true)
        action("移除进行中").assertExists()
        touch(text("订车票").point())
        waitText("编辑待办")
        pressBack()
        waitText("订车票")
        input.ime(false)
    }

    @Test fun statusDateConflictAndRestore() {
        seed("看展", "2026-12-21")
        seed("写周报")
        show()
        closeSoftKeyboard()
        text("已逾期").performClick()
        text("截止日期").performClick()
        option("无截止日期")
        waitText("筛选条件冲突")
        text("移除状态条件").performClick()
        waitText("写周报")
        text("重置").performClick()
        waitText("快捷查找")
        text("明天到期").performClick()
        text("状态").performClick()
        option("未完成（含逾期）")
        waitText("看展")
        restore.emulateSavedInstanceStateRestore()
        waitText("找到 1 条待办")
        compose.onNodeWithContentDescription("移除明天").assertExists()
        compose.onNodeWithContentDescription("移除未完成（含逾期）").assertExists()
        compose.onNodeWithTag("searchInput").performTextInput("不存在的词")
        waitText("没有找到相关待办")
        text("重置").performClick()
        waitText("换个关键词试试")
        text("清空关键词").performClick()
        waitText("快捷查找")
    }

    @Test fun customRangeCanBeCancelledWithoutLosingDeadline() {
        seed("整理文档")
        show()
        closeSoftKeyboard()
        text("无截止日期").performClick()
        waitText("整理文档")
        compose.onNodeWithContentDescription("无截止日期，已选中，可移除").performClick()
        option("自定义范围")
        text("确定").assertIsNotEnabled()
        text("取消").performClick()
        compose.onNodeWithContentDescription("移除无截止日期").assertIsDisplayed()
        text("整理文档").assertIsDisplayed()
    }

    @Test fun editDeleteAndUndoKeepFilter() {
        seed("采购清单")
        show()
        closeSoftKeyboard()
        text("无截止日期").performClick()
        waitText("采购清单")
        text("采购清单").performClick()
        waitText("编辑待办")
        text("采购清单").performTextReplacement("新的清单")
        closeSoftKeyboard()
        text("保存").performClick()
        waitText("新的清单")
        text("新的清单").performClick()
        waitText("编辑待办")
        compose.onNodeWithContentDescription("删除待办").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        waitText("没有找到相关待办")
        text("撤销").performClick()
        waitText("新的清单")
        compose.onNodeWithContentDescription("移除无截止日期").assertExists()
    }

    @Test fun deepPageSurvivesDetailsAndStateRestoration() {
        repeat(42) { seed("材料第${it}项") }
        show()
        compose.onNodeWithTag("searchInput").performTextInput("材料")
        waitText("找到 42 条待办")
        closeSoftKeyboard()
        val list = compose.onNodeWithTag("taskResults")
        list.performScrollToIndex(30)
        compose.waitUntil(8000) {
            list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.IndexForKey](35L) == 35
        }
        list.performScrollToIndex(35)
        waitText("材料第34项")
        text("材料第34项").performClick()
        waitText("编辑待办")
        pressBack()
        waitText("材料第34项")
        compose.onNodeWithTag("searchInput").assertIsNotFocused()
        restore.emulateSavedInstanceStateRestore()
        waitText("材料第34项")
        text("材料第34项").assertIsDisplayed()
    }

    @Test fun exitSearchRestoresScrolledTaskList() {
        repeat(40) { seed("列表待办第${it}项") }
        compose.setContent {
            QingjiTheme { CompositionLocalProvider(LocalAppContainer provides app) { QingjiScreen() } }
        }
        compose.waitUntil(8000) {
            compose.onAllNodesWithText("列表待办", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val list = compose.onNodeWithTag("todoList")
        fun position() = list.fetchSemanticsNode().config[
            androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        list.performScrollToIndex(39)
        val before = position()
        org.junit.Assert.assertTrue(before > 0)
        compose.onNodeWithContentDescription("搜索待办").performClick()
        waitText("按状态查找")
        closeSoftKeyboard()
        pressBack()
        org.junit.Assert.assertEquals(before, position(), .001f)
    }

    @Test fun narrowLargeTextKeepsFiltersRemovable() {
        seed("确认安排", "2026-12-21")
        show(2f, 320, dark = true)
        closeSoftKeyboard()
        text("明天到期").performScrollTo().performClick()
        text("状态").performClick()
        option("未完成（含逾期）")
        waitText("找到 1 条待办")
        compose.onNodeWithContentDescription("移除明天").assertIsDisplayed().assertTouchWidthIsEqualTo(48.dp)
        compose.onNodeWithContentDescription("移除未完成（含逾期）").assertIsDisplayed().performClick()
        text("重置").assertIsDisplayed()
    }
}
