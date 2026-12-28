package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskDetailsInput
import cn.jkp.qingji.ui.tasks.week.WeekScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import java.time.LocalDate
import java.time.ZoneId

class WeekPagingTest {
    private val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val container = AppContainer(context, databaseFactory = { db })
    private val sunday = LocalDate.of(2026, 12, 27)

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun after() { db.close() }
    }).around(WeekViewRule(false)).around(compose)

    private fun open() {
        val tasks = runBlocking {
            for (offset in listOf(-1L, 0L, 1L, 2L, 4L, 5L, 7L, 8L)) {
                val date = sunday.plusDays(offset).toString()
                check(container.tasks.save(null, TaskDetailsInput("安排-$date", "", date, "09:00", date, "10:00")))
            }
            container.tasks.observeTasks().first()
        }
        compose.setContent {
            QingjiTheme {
                Column {
                    WeekScreen(container.tasks, tasks, emptyMap(), sunday, ZoneId.systemDefault(),
                        container.weekViewStore, {}, { it() }) { _, _ -> }
                }
            }
        }
        expectDay(0)
    }

    private fun dates() = compose.onNodeWithTag("weekPager")
    private fun agenda() = compose.onNodeWithTag("agendaPager")
    private fun date(offset: Long) = compose.onNodeWithContentDescription("查看${sunday.plusDays(offset)}待办")
    private fun item(offset: Long) = compose.onNodeWithText("安排-${sunday.plusDays(offset)}")
    private fun x(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().positionInRoot.x
    private fun expectDay(offset: Long) {
        val day = sunday.plusDays(offset)
        compose.waitUntilExactlyOneExists(hasText("安排-$day"), 5000)
        date(offset).assertIsSelected()
        compose.onNodeWithText("${day.monthValue}月${day.dayOfMonth}日 ", substring = true).assertIsDisplayed()
        item(offset).assertIsDisplayed()
        val candidates = compose.onAllNodesWithText("安排-", substring = true)
        val nodes = candidates.fetchSemanticsNodes()
        // Pager 预取页也可能留在语义树中，落定后屏幕内只能有目标日的安排。
        assertEquals(1, nodes.indices.count { candidates[it].isDisplayed() })
        compose.onNodeWithText("待办详情").assertDoesNotExist()
    }

    @Test fun swipesOnlyMoveTheTouchedRegionAndShortDragsRebound() {
        open()
        val dateX = x(date(0))
        val itemX = x(item(0))
        val toggleX = x(compose.onNodeWithText("日程"))
        dates().performTouchInput {
            down(center)
            moveTo(center - Offset(width * .18f, 0f), 200)
        }
        assertTrue(x(date(0)) < dateX)
        assertEquals(itemX, x(item(0)), 1f)
        assertEquals(toggleX, x(compose.onNodeWithText("日程")), 1f)
        dates().performTouchInput { advanceEventTime(200); up() }
        expectDay(0)
        agenda().performTouchInput {
            down(Offset(width * .7f, 50f))
            moveBy(Offset(-width * .28f, 0f), 200)
        }
        assertTrue(x(item(0)) < itemX)
        assertEquals(dateX, x(date(0)), 1f)
        date(0).assertIsSelected()
        agenda().performTouchInput { cancel() }
        expectDay(0)
        dates().performTouchInput { swipeLeft() }
        expectDay(7)
        compose.onNodeWithText("该周 5 项", substring = true).assertIsDisplayed()
        agenda().performTouchInput { swipeLeft() }
        expectDay(8)
        compose.onNodeWithText("该周 1 项", substring = true).assertIsDisplayed()
        compose.onNodeWithText("今天").performClick()
        expectDay(0)
    }

    @Test fun agendaSwipesCrossWeekAndYearInBothDirections() {
        open()
        agenda().performTouchInput { swipeLeft() }
        expectDay(1)
        compose.onNodeWithText("2026–2027年").assertIsDisplayed()
        agenda().performTouchInput { swipeRight() }
        expectDay(0)
        repeat(2) { agenda().performTouchInput { swipeLeft(durationMillis = 120) } }
        expectDay(2)
        agenda().performTouchInput { swipeLeft() }
        date(3).assertIsSelected()
        compose.onNodeWithText("12月30日暂无安排").assertIsDisplayed()
        date(4).performClick()
        expectDay(4)
        agenda().performTouchInput { swipeLeft() }
        expectDay(5)
        agenda().performTouchInput { swipeRight() }
        expectDay(4)
    }

    @Test fun gridUsesWholeWeeksAndKeepsSelectedDateWhenSwitchingLayout() {
        open()
        compose.onNodeWithText("时间表").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("gridPager"), 5000)
        compose.onNodeWithTag("gridPager").performTouchInput { swipeLeft() }
        date(7).assertIsSelected()
        compose.onNodeWithTag("day-${sunday.plusDays(7)}").assertIsDisplayed()
        compose.onNodeWithTag("day-$sunday").assertDoesNotExist()
        item(7).assertIsDisplayed()
        compose.onNodeWithText("日程").performClick()
        compose.waitUntilExactlyOneExists(hasTestTag("agendaPager"), 5000)
        expectDay(7)
        dates().performTouchInput { swipeRight() }
        expectDay(0)
    }

    @Test fun verticalScrollIsIndependentAndRestoredPerDate() {
        val friday = sunday.minusDays(2).toString()
        runBlocking {
            repeat(32) {
                check(container.tasks.save(null, TaskDetailsInput("清单第${it}项", "", "", "", friday, "")))
            }
        }
        open()
        date(-2).performClick()
        fun position() = compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("agendaPager")))
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        agenda().performTouchInput { swipeUp() }
        date(-2).assertIsSelected()
        val scrolled = position()
        assertTrue(scrolled > 0)
        agenda().performTouchInput { swipeLeft() }
        expectDay(-1)
        agenda().performTouchInput { swipeRight() }
        date(-2).assertIsSelected()
        assertEquals(scrolled, position(), 1f)
    }
}
