package cn.jkp.qingji

import android.content.Context
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso.pressBack
import org.junit.rules.RuleChain
import org.junit.rules.ExternalResource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.tasks.StoredTasksScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

class TaskWeekTest {
    private val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun after() { db.close() }
    }).around(WeekViewRule(false)).around(compose)

    private fun imeVisible(): Boolean {
        val view = compose.onNodeWithText("标题").fetchSemanticsNode().root as View
        return compose.runOnUiThread {
            requireNotNull(ViewCompat.getRootWindowInsets(view)).isVisible(WindowInsetsCompat.Type.ime())
        }
    }

    @Test fun weekUsesStoredTasksAndOpensTheExistingEditor() {
        val container = AppContainer(context, databaseFactory = { db })
        val monday = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault())
        .toLocalDate().with(DayOfWeek.MONDAY)
        runBlocking {
            suspend fun add(title: String, day: Int, start: String, end: String, days: Int = 0): Long {
                val date = monday.plusDays(day.toLong())
                return requireNotNull(container.tasks.saveRecord(null, TaskDetailsInput(
                    title, "会议室 A", date.toString(), start, date.plusDays(days.toLong()).toString(), end)))
            }
            container.tasks.setCompleted(add("周会", 0, "09:00", "10:00"), true)
            add("开发", 2, "09:30", "11:30")
            add("评审", 2, "10:00", "10:30")
            add("出差", 4, "23:30", "01:00", 1)
            add("交稿", 1, "", "")
            container.tasks.create("整理资料", "")
        }
        compose.setContent {
            QingjiTheme {
                CompositionLocalProvider(LocalAppContainer provides container) { StoredTasksScreen() }
            }
        }
        fun waitFor(text: String) = compose.waitUntil(10000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        fun date(i: Long) = compose.onNodeWithContentDescription("查看${monday.plusDays(i)}待办").performClick()
        fun button(text: String) = compose.onNodeWithContentDescription(text).performClick()
        fun label(text: String) = compose.onNodeWithText(text)
        button("切换到周视图")
        waitFor("5小时")
        label("日程").assertIsSelected()
        date(0)
        compose.onNode(hasText("周会") and hasContentDescription("已完成")).assertIsDisplayed()
        date(1)
        label("交稿").assertIsDisplayed()
        label("未安排 · 1").performClick()
        label("整理资料").assertIsDisplayed()
        compose.onNode(hasText("关闭") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithContentDescription("上一周").assertDoesNotExist()
        compose.onNodeWithContentDescription("下一周").assertDoesNotExist()
        compose.onNodeWithTag("weekPager").performTouchInput { swipeLeft() }
        waitFor("计划 0分")
        compose.onNodeWithTag("weekPager").performTouchInput { swipeRight() }
        waitFor("5小时")
        date(2)
        label("09:30").assertIsDisplayed()
        label("11:30").assertIsDisplayed()
        label("开发").performClick()
        label("待办详情").assertIsDisplayed()
        label("会议室 A").assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        button("关闭待办详情")
        label("开发").assertIsDisplayed()
        label("时间表").performClick()
        waitFor("2 项重叠")
        label("2 项重叠").performClick()
        label("评审").performClick()
        label("待办详情").assertIsDisplayed()
        button("关闭待办详情")
        button("切换到列表视图")
        label("进行中").assertIsDisplayed()
        button("切换到周视图")
        waitFor("5小时")
        label("时间表").assertIsSelected()
        date(2)
        label("日程").performClick()
        waitFor("开发")
        label("开发").performClick()
        label("编辑").performClick()
        label("编辑待办").assertIsDisplayed()
        label("标题").assertIsNotFocused()
        check(!imeVisible())
        label("标题").performClick()
        label("标题").assertIsFocused()
        compose.waitUntil(15000) { imeVisible() }
        label("标题").performTextReplacement("开发新版")
        pressBack()
        compose.waitUntil(15000) { !imeVisible() }
        waitFor("时间冲突 · 评审，仍可保存")
        label("保存").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(8000) {
            compose.onAllNodesWithText("编辑待办").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("开发新版").fetchSemanticsNodes().isNotEmpty()
        }
        date(4)
        label("出差").performClick()
        compose.onNodeWithText("${monday.plusDays(4)} 23:30 – ${monday.plusDays(5)} 01:00").assertIsDisplayed()
        button("关闭待办详情")
        label("时间表").performClick()
        // 布局开关在日程视图也可见。等切到时间表并重建分页器后再横滑翻周。
        compose.waitUntil(10000) {
            compose.onAllNodes(hasText("时间表") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("weekPager").performTouchInput { swipeRight() }
        waitFor("计划 0分")
        compose.onNodeWithContentDescription("当前时间", substring = true).assertDoesNotExist()
        label("今天").performClick()
        waitFor("5小时")
        compose.onNodeWithContentDescription("当前时间", substring = true).assertIsDisplayed()
        button("选择日期")
        label("确定").assertIsDisplayed()
        label("取消").performClick()
    }
}
