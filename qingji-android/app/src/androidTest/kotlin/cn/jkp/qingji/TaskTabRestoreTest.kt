package cn.jkp.qingji

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class TaskTabRestoreTest {
    @get:Rule val layout = WeekViewRule(true)
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun roundTrip(tab: String = "我的", recreate: Boolean = false) {
        compose.onNodeWithText(tab).performClick()
        compose.onNodeWithContentDescription("搜索待办").assertDoesNotExist()
        if (recreate) compose.activityRule.scenario.recreate()
        compose.onNodeWithText("待办").performClick()
    }

    private fun button(label: String) = compose.onNodeWithContentDescription(label).performClick()

    private fun nextPeriod(tag: String) {
        compose.onNodeWithTag(tag).performTouchInput { swipeLeft() }
        compose.waitForIdle()
    }

    private fun awaitDate(date: LocalDate) {
        compose.onNodeWithContentDescription("切换到列表视图").assertIsDisplayed()
        compose.waitUntilExactlyOneExists(hasTestTag("day-$date"), 5000)
        compose.onNodeWithTag("day-$date").assertIsDisplayed()
    }

    private fun searchAndReturn() {
        button("搜索待办")
        compose.onNodeWithText("按状态查找").assertExists()
        compose.onNodeWithTag("taskResults").assertDoesNotExist()
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithTag("searchInput").assertDoesNotExist()
    }

    @Test fun searchReturnsToSameCalendarDateAndLayout() {
        val next = LocalDate.now().plusWeeks(1)
        button("切换到周视图")
        nextPeriod("weekPager")
        awaitDate(next)
        val grid = compose.onNodeWithTag("weekGrid")
        grid.performTouchInput { swipeUp() }
        fun offset() = grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val scrolled = offset()
        searchAndReturn()
        awaitDate(next)
        assertEquals(scrolled, offset(), 1f)
        compose.onNodeWithText("日程").performClick()
        searchAndReturn()
        compose.onNodeWithText("日程").assertIsSelected()
        compose.onNodeWithContentDescription("查看${next}待办").assertExists()
        button("切换日历视图")
        compose.onNodeWithText("月视图").performClick()
        nextPeriod("calendarPager")
        val date = next.plusMonths(1).withDayOfMonth(10)
        val cell = "打开${date}日视图"
        compose.waitUntilExactlyOneExists(hasContentDescription(cell), 5000)
        searchAndReturn()
        compose.onNodeWithContentDescription(cell).performScrollTo().performClick()
        awaitDate(date)
        searchAndReturn()
        awaitDate(date)
    }

    @Test fun nextWeekKeepsScrollAcrossNavigation() {
        val next = LocalDate.now().plusWeeks(1)
        button("切换到周视图")
        nextPeriod("weekPager")
        awaitDate(next)
        val grid = compose.onNodeWithTag("weekGrid")
        fun position() = grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val before = position()
        grid.performTouchInput { swipeUp() }
        val scrolled = position()
        assertTrue(scrolled > before)
        roundTrip()
        awaitDate(next)
        assertEquals(scrolled, position(), 1f)
    }

    @Test fun monthAndDaySurviveChatAndRecreation() {
        val date = LocalDate.now().plusMonths(1).withDayOfMonth(10)
        button("切换到周视图")
        button("切换日历视图")
        compose.onNodeWithText("月视图").performClick()
        nextPeriod("calendarPager")
        compose.waitUntilExactlyOneExists(hasContentDescription("打开${date}日视图"), 5000)
        roundTrip("对话", recreate = true)
        val cell = "打开${date}日视图"
        compose.waitUntilExactlyOneExists(hasContentDescription(cell), 5000)
        compose.onNodeWithContentDescription(cell).performScrollTo().performClick()
        awaitDate(date)
        roundTrip()
        awaitDate(date)
        for (label in listOf("上一日", "下一日", "上一周", "下一周", "上一月", "下一月")) {
            compose.onNodeWithContentDescription(label).assertDoesNotExist()
        }
        button("切换到列表视图")
        roundTrip()
        compose.onNodeWithTag("todoList").assertIsDisplayed()
    }

    @Test fun listKeepsStatusTab() {
        for (label in listOf("已逾期", "已完成", "进行中")) {
            compose.onNodeWithText(label).performClick()
            val pager = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasTestTag("todoList")))
            fun position() = pager.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()
            val before = position()
            searchAndReturn()
            assertEquals(before, position(), .001f)
            roundTrip()
            assertEquals(before, position(), .001f)
        }
    }
}
