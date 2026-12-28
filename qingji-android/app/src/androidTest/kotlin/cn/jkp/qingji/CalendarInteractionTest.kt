package cn.jkp.qingji

import android.content.Context
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.Espresso.closeSoftKeyboard
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.PeriodKind
import java.time.LocalTime
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.*
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.tasks.StoredTasksScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import java.time.Instant
import java.time.ZoneId

class CalendarInteractionTest {
    private val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val container = AppContainer(context, databaseFactory = { db })
    private val repo = container.tasks
    private val day = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault()).toLocalDate()
    private val input = TaskDetailsInput("排期", "", day.toString(), "09:00", day.toString(), "10:00")

    // 先释放页面及其 Room Flow 订阅，再关闭独立内存库。
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun after() { db.close() }
    }).around(WeekViewRule(true)).around(compose)

    private fun waitFor(text: String) = compose.waitUntil(8000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun open() {
        compose.setContent {
            QingjiTheme {
                CompositionLocalProvider(LocalAppContainer provides container) { StoredTasksScreen() }
            }
        }
        compose.onNodeWithContentDescription("切换到周视图").performClick()
        waitFor("本周 ")
    }

    @Test fun taskListRestoresScrollAfterVisitingMine() {
        runBlocking { repeat(40) { repo.create("导航回归-$it", "") } }
        compose.setContent {
            QingjiTheme {
                CompositionLocalProvider(LocalAppContainer provides container) { QingjiScreen() }
            }
        }
        waitFor("导航回归-")
        val list = compose.onNodeWithTag("todoList")
        fun position() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        list.performScrollToIndex(20)
        val scrolled = position()
        assertTrue(scrolled > 0f)
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true).assertIsDisplayed()
        compose.onNodeWithText("待办").performClick()
        waitFor("导航回归-")
        assertEquals(scrolled, position(), .001f)
    }

    @Test fun singleAllDayItemReturnsToEmptySheetWithUndoAfterDeletion() {
        runBlocking { repo.save(null, TaskDetailsInput("当天唯一任务", "", "", "", day.toString(), "")) }
        compose.setContent {
            QingjiTheme {
                CompositionLocalProvider(LocalAppContainer provides container) { QingjiScreen() }
            }
        }
        compose.onNodeWithContentDescription("切换到周视图").performClick()
        waitFor("本周 1 项")
        compose.onNodeWithContentDescription("打开${day}清单").performClick()
        val inSheet = hasAnyAncestor(hasTestTag("dayAgendaSheet"))
        val task = hasText("当天唯一任务") and inSheet
        compose.onNode(task).performClick()
        waitFor("待办详情")
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitUntilExactlyOneExists(task, 8000)
        compose.onNode(task).performClick()
        compose.onNodeWithContentDescription("删除待办").performClick()
        compose.confirmDeletion()
        compose.waitUntilExactlyOneExists(hasText("这一天暂无安排") and inSheet, 5000)
        compose.onNode(hasText("撤销") and inSheet).assertIsDisplayed().performClick()
        compose.waitUntilExactlyOneExists(task, 8000)
    }

    @Test fun daySheetKeepsHeightAndRestoresBothScrollPositionsAfterDetails() {
        val target = day.plusWeeks(1)
        val empty = target.plusDays(if (target.dayOfWeek.value == 7) -1 else 1)
        runBlocking {
            repeat(16) {
                repo.save(null, TaskDetailsInput("全天事项-$it", "", "", "", target.toString(), ""))
            }
        }
        compose.setContent {
            QingjiTheme {
                CompositionLocalProvider(LocalAppContainer provides container) { QingjiScreen() }
            }
        }
        fun button(label: String) = compose.onNodeWithContentDescription(label).performClick()
        fun position(node: SemanticsNodeInteraction) =
            node.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        fun sheetHeight() = compose.onNodeWithTag("dayAgendaSheet").assertIsDisplayed().fetchSemanticsNode().size.height
        fun dayRows() = compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("dayAgendaSheet")))
        fun awaitSheet() = compose.waitUntilExactlyOneExists(hasTestTag("dayAgendaSheet"), 8000)
        button("切换到周视图")
        waitFor("本周 ")
        compose.onNodeWithTag("weekPager").performTouchInput { swipeLeft() }
        waitFor("全天 16 项")
        val grid = compose.onNodeWithTag("weekGrid")
        grid.performTouchInput { swipeUp() }
        val time = position(grid)
        button("打开${empty}清单")
        waitFor("这一天暂无安排")
        val half = sheetHeight()
        val root = compose.onNodeWithTag("dayAgendaSheet").fetchSemanticsNode().root as android.view.View
        val window = compose.runOnUiThread { root.rootView.height }
        assertEquals(window / 2f, half.toFloat(), 2f)
        compose.onNode(hasText("关闭") and hasAnyAncestor(isDialog())).performClick()
        button("打开${target}清单")
        awaitSheet()
        assertEquals(half, sheetHeight())
        dayRows().performScrollToIndex(7)
        val listOffset = position(dayRows())
        assertTrue(listOffset > 0)
        val row = compose.onAllNodes(hasText("全天事项-", substring = true) and hasClickAction() and
            hasAnyAncestor(hasTestTag("dayAgendaSheet")))[1]
        row.performTouchInput { click(Offset(width - 24.dp.toPx(), centerY)) }
        waitFor("待办详情")
        compose.onNodeWithText("标题").assertIsNotFocused()
        compose.onNodeWithContentDescription("关闭待办详情").assertDoesNotExist()
        pressBack()
        awaitSheet()
        assertEquals(listOffset, position(dayRows()), .001f)
        row.performClick()
        waitFor("待办详情")
        compose.onNodeWithText("标题").performTextReplacement("保存后的日程")
        closeSoftKeyboard()
        compose.onNodeWithText("保存").performClick()
        awaitSheet()
        waitFor("保存后的日程")
        assertEquals(half, sheetHeight())
        pressBack()
        compose.waitUntilDoesNotExist(hasTestTag("dayAgendaSheet"), 8000)
        assertEquals(time, position(grid), 1f)
    }

    @Test fun monthDrillsIntoDayAndReturnsToWeek() {
        runBlocking { repo.save(null, input) }
        open()
        compose.onNodeWithContentDescription("切换日历视图").performClick()
        compose.onNodeWithText("月视图").performClick()
        waitFor("本月待办")
        compose.onNodeWithContentDescription("打开${day}日视图").performScrollTo().performClick()
        waitFor("本日待办")
        compose.onNodeWithText("09:00–10:00", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("切换日历视图").performClick()
        compose.onNodeWithText("周视图").performClick()
        waitFor("本周 ")
    }

    @Test fun longPressAndCustomStylePersist() {
        open()
        compose.onNodeWithTag("day-$day").performTouchInput {
            longClick(Offset(center.x, height * 0.4f))
        }
        waitFor("新建待办")
        compose.onNodeWithText("无类型").performScrollTo().performClick()
        waitFor("自定义类型")
        compose.onNodeWithText("自定义类型").performClick()
        compose.onNodeWithText("类型名称").performTextInput("阅读")
        closeSoftKeyboard()
        compose.onNodeWithContentDescription("选择颜色 #5875D8").performClick()
        compose.onNodeWithText("保存类型").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("保存类型").fetchSemanticsNodes().isEmpty() }
        waitFor("阅读")
        compose.onNodeWithContentDescription("标记待定").assertDoesNotExist()
        compose.onNodeWithText("待定").assertDoesNotExist()
        compose.onNodeWithText("标题").performScrollTo().performTextInput("新排期")
        closeSoftKeyboard()
        compose.onNodeWithText("保存").performScrollTo().performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("阅读", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking {
            val task = repo.observeTasks().first().single()
            val type = repo.types().first().first { it.name == "阅读" }
            assertEquals(type.id, task.typeId)
            assertEquals(0x5875D8, type.rgb)
            assertFalse(task.tentative)
            assertTrue(task.startReminder && task.dueReminder)
            assertEquals(day.toString(), task.startDate)
            assertTrue(task.startTime != null && task.dueTime != null)
        }
    }

    @Test fun moveRequiresSaveAndWarnsWithoutBlocking() {
        val id = runBlocking {
            repo.save(null, input.copy(title = "占用", startTime = "10:00", dueTime = "11:00"))
            requireNotNull(repo.saveRecord(null, input))
        }
        open()
        waitFor("排期")
        compose.onNodeWithText("排期").performTouchInput {
            down(center)
            advanceEventTime(750)
            moveBy(Offset(0f, height.toFloat()))
            up()
        }
        waitFor("编辑待办")
        waitFor("时间冲突")
        runBlocking { assertEquals("09:00", repo.findActive(id)?.startTime) }
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("10:00–11:00 排期", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking { assertEquals("10:00", repo.findActive(id)?.startTime) }
    }

    @Test fun resizingBottomPreservesStart() {
        val id = runBlocking { requireNotNull(repo.saveRecord(null, input)) }
        open()
        waitFor("排期")
        compose.onNodeWithText("排期").performTouchInput {
            down(Offset(center.x, height - 3f))
            advanceEventTime(750)
            moveBy(Offset(0f, height / 2f))
            up()
        }
        waitFor("编辑待办")
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("09:00–10:30 排期", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking { assertEquals("10:30", repo.findActive(id)?.dueTime) }
        runBlocking { assertEquals("09:00", repo.findActive(id)?.startTime) }
    }

    @Test fun repeatedDragOpensSeriesWithoutChangingTheSlot() {
        val rule = RepeatRule(PeriodKind.DAILY, day, times = setOf(LocalTime.of(10, 0)), end = day)
        val id = runBlocking { requireNotNull(repo.saveRecord(null, input.copy(repeatRule = rule.encode()))) }
        open()
        waitFor("排期")
        compose.onNodeWithText("排期").performTouchInput {
            down(center)
            advanceEventTime(750)
            moveBy(Offset(0f, height.toFloat()))
            up()
        }
        waitFor("修改将应用于整组重复待办")
        compose.onNode(hasContentDescription("开始，", substring = true) and hasContentDescription("09:00", substring = true)).assertExists()
        runBlocking { assertEquals(rule.encode(), repo.findActive(id)?.repeatRule) }
    }

    @Test fun cancelMovedDraftKeepsOriginalTime() {
        val id = runBlocking { requireNotNull(repo.saveRecord(null, input)) }
        open()
        waitFor("排期")
        compose.onNodeWithText("排期").performTouchInput {
            down(center)
            advanceEventTime(750)
            moveBy(Offset(0f, height.toFloat()))
            up()
        }
        waitFor("编辑待办")
        compose.onNodeWithContentDescription("11:00", substring = true).assertExists()
        pressBack()
        compose.waitUntil(5000) { compose.onAllNodesWithText("编辑待办").fetchSemanticsNodes().isEmpty() }
        runBlocking { assertEquals("09:00", repo.findActive(id)?.startTime) }
    }

    @Test fun metadataSurvivesOtherEditPaths() = runBlocking {
        val type = repo.saveType(null, "阅读", 0xAA3344)
        val id = requireNotNull(repo.saveRecord(null, input.copy(style = TaskStyle(type, true))))
        repo.saveType(type, "学习", 0xAA5544)
        assertTrue(runCatching { repo.saveType(null, "会议", 0) }.isFailure)
        repo.save(id, input.copy(title = "改名"))
        val edited = requireNotNull(repo.findActive(id))
        assertEquals(type, edited.typeId)
        assertTrue(edited.tentative)
        assertEquals("学习", repo.types().first().first { it.id == type }.name)
    }
}
