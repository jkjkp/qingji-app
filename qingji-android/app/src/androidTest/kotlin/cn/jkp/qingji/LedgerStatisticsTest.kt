package cn.jkp.qingji

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.ledger.LedgerScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.time.Instant
import java.time.ZoneId

class LedgerStatisticsTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
    private val repo = LedgerRepository(db)
    private val zone = ZoneId.systemDefault()
    private val now = SystemTimeProvider.nowMillis()
    private val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    private val period = TrendRange.MONTH.period(today)

    @After fun close() = db.close()

    @Test fun snapshotIncludesOnlyInRangeRecordsAndSplitsRefunds() = runBlocking {
        val food = repo.addCategory("吃饭")
        val ride = repo.addCategory("车票")
        val start = period.from(zone)
        val end = period.until(zone)
        repo.save(null, LedgerInput("expense", false, "100", food, "前期", start - 1))
        repo.save(null, LedgerInput("expense", false, "25", food, "首日", start))
        repo.save(null, LedgerInput("expense", false, "15", ride, "末日", end - 1))
        repo.save(null, LedgerInput("expense", false, "60", ride, "超出范围", end))
        repo.save(null, LedgerInput("income", true, "55", food, "退款", now))
        repo.save(null, LedgerInput("income", false, "22", ride, "普通收入", now))
        val s = repo.observeStatistics(period, zone, TrendRange.MONTH.grains(period.days)).first()
        assertEquals(4000L, s.total.expense)
        assertEquals(7700L, s.total.income)
        assertEquals(10000L, s.snapshot.previous.expense)
        assertEquals(listOf(2500L, 1500L), s.snapshot.gross.map { it.amount })
        assertEquals(listOf(1500L, -3000L), s.snapshot.afterRefunds.map { it.amount })
        assertEquals(133L, s.dailyAverage)
        assertEquals(period.start to 2500L, s.peakDay)
        val bucket = s.series.getValue(TrendGrain.DAY).buckets.last()
        fun count(slice: BillSlice) = s.details(slice, food, bucket, TrendMetric.EXPENSE).size
        assertEquals(1, count(BillSlice.CATEGORY))
        assertEquals(2, count(BillSlice.AFTER_REFUNDS))
        assertEquals(1, count(BillSlice.PERIOD))
        assertEquals(2, count(BillSlice.LARGEST))
    }

    private fun tag(value: String) = compose.onNodeWithTag(value)
    private fun waitFor(value: String) {
        compose.waitUntil(8000) { compose.onAllNodesWithTag(value).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun showAnalysis(name: String) {
        compose.onNodeWithTag("statsList").performScrollToNode(hasTestTag("analysis-$name"))
        tag("analysis-$name").performScrollTo().performClick()
    }
    private fun back() = compose.onNodeWithContentDescription("返回").performClick()

    @Test fun categoryRefundAndUndoKeepTheSameSlice() {
        val (category, refund) = runBlocking {
            val id = repo.addCategory("火车票")
            repo.save(null, LedgerInput("expense", false, "10", id, "出行", now))
            id to repo.save(null, LedgerInput("income", true, "15", id, "退票", now))
        }
        compose.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
        compose.onNodeWithContentDescription("统计").performClick()
        waitFor("trendChart")
        tag("trend-range").performClick()
        tag("trend-range-自定义范围").performScrollTo().performClick()
        compose.onNodeWithText("确定").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("近 30 天").assertExists()
        tag("trendChart").performTouchInput { swipeLeft() }
        compose.onNodeWithText("支出 ¥0.00").assertExists()
        tag("trendReadout").assertIsNotEnabled()
        showAnalysis("分类排行")
        val row = tag("category-$category")
        row.performScrollTo().assertTextContains("100%").performClick()
        waitFor("statDetails")
        tag("statEntry-$refund").assertDoesNotExist()
        back()
        waitFor("statsList")
        tag("category-扣除退款").performScrollTo().performClick()
        row.performScrollTo().assertTextContains("−¥5.00").performClick()
        waitFor("statDetails")
        tag("statEntry-$refund").performClick()
        compose.onNodeWithContentDescription("删除账目").performClick()
        compose.confirmDeletion()
        compose.awaitUndo()
        waitFor("statDetails")
        tag("statEntry-$refund").assertDoesNotExist()
        compose.onNodeWithText("撤销").performClick()
        waitFor("statEntry-$refund")
        back()
        waitFor("statsList")
        tag("category-扣除退款").assertIsSelected()
        row.assertTextContains("−¥5.00")
    }

    @Test fun drillDownAndEditingPreserveRangeAndAnalysisTab() {
        val id = runBlocking {
            val food = repo.addCategory("午饭")
            repo.save(null, LedgerInput("expense", false, "25", food, "工作餐", now))
        }
        val restore = StateRestorationTester(compose)
        restore.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
        compose.onNodeWithContentDescription("统计").performClick()
        waitFor("trendChart")
        tag("trend-range").performClick()
        tag("trend-range-近 7 天").performClick()
        waitFor("trendChart")
        tag("trend-metric-收入").performClick()
        compose.onNodeWithText("这段时间没有收入").assertExists()
        tag("trend-metric-结余").performClick()
        compose.onNodeWithText("结余 −¥25.00").assertExists()
        showAnalysis("星期分布")
        tag("weekday-${today.dayOfWeek.value}").performScrollTo().performClick()
        waitFor("statDetails")
        tag("statEntry-$id").performClick()
        compose.onNodeWithContentDescription("金额（元）").performTextReplacement("35.00")
        compose.onNodeWithText("保存").performClick()
        waitFor("statDetails")
        compose.onNodeWithText("−¥35.00").assertExists()
        back()
        waitFor("statsList")
        tag("analysis-星期分布").assertIsSelected()
        showAnalysis("大额支出")
        tag("statEntry-$id").performScrollTo().performClick()
        back()
        waitFor("statsList")
        tag("analysis-大额支出").assertIsSelected()
        restore.emulateSavedInstanceStateRestore()
        waitFor("statsList")
        tag("statsList").performScrollToIndex(0)
        compose.onNodeWithText("近 7 天").assertExists()
        tag("trend-metric-结余").assertIsSelected()
        tag("trendReadout").performScrollTo().performClick()
        waitFor("ledgerSummary")
        compose.onNodeWithContentDescription("统计").assertExists()
    }
}
