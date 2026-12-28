package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.ui.tasks.week.WeekScreen
import cn.jkp.qingji.ui.tasks.TasksHeader
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import java.time.LocalDate
import java.time.ZoneId

class CalendarDateLayoutTest {
    private val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val container = AppContainer(context, databaseFactory = { db })
    private val repo = container.tasks
    // 先释放页面及其 Room Flow 订阅，再关闭独立内存库。
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun after() { db.close() }
    }).around(compose)

    private fun waitFor(text: String) = compose.waitUntil(8000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun checkLine(label: String, matcher: SemanticsMatcher = hasText(label)) {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNode(matcher, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        val layout = results.single()
        assertEquals(label, 1, layout.lineCount)
        // Compose 语义树使用列的最大宽度重建段落，按实际字形范围检查水平截断。
        assertFalse(label, layout.didOverflowHeight || layout.isLineEllipsized(0))
        assertTrue(label, layout.getLineLeft(0) >= 0 && layout.getLineRight(0) <= layout.size.width)
        assertEquals(label, label.length, layout.getLineEnd(0))
    }

    @Test fun narrowToolbarKeepsMonthAndCrossYearRangeCompleteAtDefaultSize() {
        compose.setContent {
            QingjiTheme {
                Column(Modifier.width(320.dp)) {
                    WeekScreen(repo, emptyList(), emptyMap(), LocalDate.of(2026, 12, 20),
                        ZoneId.systemDefault(), container.weekViewStore, {}, { menu ->
                            TasksHeader({}, {}, true, {}, menu)
                        }) { _, _ -> }
                }
            }
        }
        waitFor("时间表")
        checkLine("2026年12月")
        val title = compose.onNodeWithText("待办").fetchSemanticsNode().boundsInRoot
        val view = compose.onNodeWithText("周视图").fetchSemanticsNode().boundsInRoot
        assertTrue(view.left >= title.right && view.center.y in title.top..title.bottom)
        compose.onNodeWithContentDescription("上一周").assertDoesNotExist()
        compose.onNodeWithContentDescription("下一周").assertDoesNotExist()
        repeat(2) {
            compose.onNodeWithTag("weekPager").performTouchInput { swipeLeft() }
            compose.waitForIdle()
        }
        waitFor("2026–2027年")
        checkLine("2026–2027年")
    }

    @Test fun weekAndMonthKeepDatesOnOneLineAtDoubleFontScale() {
        val today = LocalDate.of(2026, 12, 20)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                QingjiTheme {
                    Column(Modifier.width(320.dp)) {
                        WeekScreen(repo, emptyList(), emptyMap(), today, ZoneId.systemDefault(), container.weekViewStore, {}, { it() }) { _, _ -> }
                    }
                }
            }
        }
        fun checkDate(number: Int, description: String) {
            checkLine("$number", hasText("$number") and hasAnyAncestor(hasContentDescription(description)))
        }
        waitFor("时间表")
        for (n in 14..20) checkDate(n, "查看${today.withDayOfMonth(n)}待办")
        checkLine("2026年12月")
        compose.onNodeWithContentDescription("切换日历视图").performClick()
        compose.onNodeWithText("月视图").performClick()
        waitFor("本月待办")
        for (n in 1..31) checkDate(n, "打开${today.withDayOfMonth(n)}日视图")
        checkLine("2026年12月")
    }
}
