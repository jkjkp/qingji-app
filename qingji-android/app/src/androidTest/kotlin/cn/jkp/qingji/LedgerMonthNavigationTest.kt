package cn.jkp.qingji

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.LedgerInput
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.domain.ledger.currentMonth
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.ledger.LedgerMonthStrip
import cn.jkp.qingji.ui.ledger.LedgerScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId

class LedgerMonthNavigationTest {
    @get:Rule val compose = createComposeRule()
    private val restore = StateRestorationTester(compose)
    private val current = YearMonth.of(2026, 12)

    private fun text(value: String) = compose.onNodeWithText(value)
    private fun action(value: String) = compose.onNodeWithContentDescription(value)
    private fun waitText(value: String) = compose.waitUntil(10000) {
        compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()
    }

    private fun strip(scale: Float = 1f) {
        restore.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                QingjiTheme {
                    var date by rememberSaveable { mutableStateOf(current.toString()) }
                    Box(Modifier.width(320.dp)) {
                        LedgerMonthStrip(YearMonth.parse(date), 123, current) { date = it.toString() }
                    }
                }
            }
        }
    }

    private fun pickFromSheet(month: YearMonth) {
        action("选择月份").performClick()
        val label = compose.onNodeWithContentDescription("选择年份").fetchSemanticsNode()
        val shown = label.config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text.removeSuffix("年").toInt()
        repeat((shown - month.year).coerceAtLeast(0)) { action("上一年").performClick() }
        repeat((month.year - shown).coerceAtLeast(0)) { action("下一年").performClick() }
        text("${month.monthValue}月").performClick()
    }

    @Test fun directJumpYearGridAndReturnToCurrentMonth() {
        strip()
        text("回本月").assertDoesNotExist()
        action("上个月").assertDoesNotExist()
        action("下个月").assertDoesNotExist()
        pickFromSheet(YearMonth.of(2027, 1))
        text("2027年1月").assertIsDisplayed()
        text("2027年1月").performClick()
        text("1月").assertIsSelected()
        pickFromSheet(YearMonth.of(2025, 3))
        text("2025年3月").assertIsDisplayed()
        text("回本月").performClick()
        action("选择月份").performClick()
        text("2026年").performClick()
        text("2024").performClick()
        text("5月").performClick()
        text("2024年5月").performClick()
        text("回到本月").performClick()
        text("2026年12月").assertIsDisplayed()
    }

    @Test fun browsingYearIsTemporaryAcrossRestoreAndCancel() {
        strip()
        action("选择月份").performClick()
        action("下一年").performClick()
        restore.emulateSavedInstanceStateRestore()
        text("2027年").assertIsDisplayed()
        text("取消").performClick()
        text("2026年12月").assertIsDisplayed()
        action("选择月份").performClick()
        text("12月").assertIsSelected()
    }

    @Test fun narrowLargeTextKeepsActionsSeparate() {
        strip(2f)
        pickFromSheet(YearMonth.of(2026, 11))
        val date = text("2026年11月").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val home = text("回本月").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val overlap = date.left < home.right && home.left < date.right && date.top < home.bottom && home.top < date.bottom
        assertTrue(!overlap)
        action("上个月").assertDoesNotExist()
        action("下个月").assertDoesNotExist()
        text("共 123 笔").assertIsDisplayed()
        text("回本月").performClick()
        action("选择月份").performClick()
        text("12月").assertIsSelected()
        text("3月").performClick()
        text("2026年3月").assertIsDisplayed()
    }

    @Test fun switchAtListEndResetsScrollAndSelectionLocksMonth() {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), QingjiDatabase::class.java).build()
        val repo = LedgerRepository(db)
        val now = SystemTimeProvider.nowMillis()
        val month = currentMonth(now)
        val other = month.minusMonths(1)
        val time = other.atDay(15).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        try {
            runBlocking {
                val category = repo.addCategory("交通")
                repeat(18) { repo.save(null, LedgerInput("expense", false, "1", category, "本月行程$it", now)) }
                repo.save(null, LedgerInput("expense", false, "23", category, "上月行程", time))
            }
            compose.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
            waitText("共 18 笔")
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText("月结", substring = true))
            action("选择月份").performClick()
            text("取消").performClick()
            compose.onNodeWithText("月结", substring = true).assertIsDisplayed()
            pickFromSheet(other)
            waitText("上月行程")
            text("共 1 笔").assertIsDisplayed()
            compose.onNodeWithTag("ledgerSummary").assertIsDisplayed()
            text("选择").performClick()
            action("选择月份").assertDoesNotExist()
            action("上个月").assertDoesNotExist()
            action("下个月").assertDoesNotExist()
            text("取消").performClick()
            action("上个月").assertDoesNotExist()
            action("下个月").assertDoesNotExist()
            pickFromSheet(other.minusMonths(1))
            waitText("还没有账目")
            text("回本月").performClick()
            waitText("共 18 笔")
            compose.onNodeWithTag("ledgerSummary").assertIsDisplayed()
        } finally { db.close() }
    }
}
