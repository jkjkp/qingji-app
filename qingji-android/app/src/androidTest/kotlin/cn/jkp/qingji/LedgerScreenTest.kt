package cn.jkp.qingji

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import cn.jkp.qingji.data.database.*
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.ui.ledger.LedgerScreen
import cn.jkp.qingji.ui.labels.LabelScreen
import cn.jkp.qingji.ui.labels.LabelTab
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import java.util.UUID

class LedgerScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun addThenClearTitleKeepsNoteAndAmount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).addCallback(LEDGER_CREATE_CALLBACK).build()
        val repo = LedgerRepository(db)
        try {
            runBlocking { repo.observeCategories().first() }
            compose.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
            compose.onNodeWithContentDescription("新增账目").performClick()
            compose.onNodeWithText("金额（元）").performTextInput("128")
            compose.onNodeWithText("标题（可选）").performScrollTo().performTextInput("晚饭")
            compose.onNodeWithText("备注（可选）").performScrollTo().performTextInput("海底捞，和朋友一起")
            closeSoftKeyboard()
            compose.onNodeWithText("保存账目").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("新增账目").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("海底捞，和朋友一起").assertIsDisplayed()
            compose.onNodeWithText("晚饭").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("标题").performTextClearance()
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("新增账目").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("晚饭").assertDoesNotExist()
            compose.onNodeWithText("海底捞，和朋友一起").assertIsDisplayed()
            val row = runBlocking { repo.observeEntries(0, Long.MAX_VALUE).first().single() }
            assertNull(row.title)
            assertEquals("海底捞，和朋友一起", row.note)
            assertEquals(12800L, row.amountFen)
        } finally { db.close() }
    }

    @Test fun summaryFollowsSelectedMonth() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).addCallback(LEDGER_CREATE_CALLBACK).build()
        val repo = LedgerRepository(db)
        val now = cn.jkp.qingji.domain.time.SystemTimeProvider.nowMillis()
        val previous = cn.jkp.qingji.domain.ledger.currentMonth(now).minusMonths(1).atDay(15)
            .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        try {
            runBlocking {
                val category = repo.observeCategories().first().first().id
                repo.save(null, LedgerInput("expense", false, "12.34", category, "午餐", now))
                repo.save(null, LedgerInput("expense", false, "56.78", category, "晚餐", previous))
            }
            compose.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("−¥12.34").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("ledgerSummary").assertExists()
            // The month appears once, in the strip; the list no longer repeats it in a heading.
            compose.onNodeWithText("共 1 笔").assertExists()
            compose.onNodeWithContentDescription("上个月").assertDoesNotExist()
            compose.onNodeWithContentDescription("下个月").assertDoesNotExist()
            compose.onNodeWithContentDescription("选择月份").performClick()
            val prevMonth = cn.jkp.qingji.domain.ledger.currentMonth(now).minusMonths(1)
            if (prevMonth.year < cn.jkp.qingji.domain.ledger.currentMonth(now).year) {
                compose.onNodeWithContentDescription("上一年").performClick()
            }
            compose.onNodeWithText("${prevMonth.monthValue}月").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("−¥56.78").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("回本月").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("−¥12.34").fetchSemanticsNodes().isNotEmpty() }
        } finally { db.close() }
    }

    @Test fun incomeRefundAndCategoryManagement() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).addCallback(LEDGER_CREATE_CALLBACK).build()
        val repo = LedgerRepository(db)
        try {
            runBlocking { repo.observeCategories().first() }
            compose.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
            compose.onNodeWithContentDescription("新增账目").performClick()
            compose.onNodeWithText("收入").performClick()
            compose.onNodeWithText("这是退款（沿用原消费类别）").performClick()
            compose.onNodeWithText("金额（元）").performTextInput("10.25")
            closeSoftKeyboard()
            compose.onNodeWithText("保存账目").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("+¥10.25").fetchSemanticsNodes().isNotEmpty() }
            // The month only took in a refund, so 结余 = 收入 − 支出 is positive and the third column
            // reads 「结余 +¥10.25」 — one name, sign carries the direction.
            compose.onNodeWithText("结余").assertExists()
            compose.onNodeWithText("净支出").assertDoesNotExist()
            // 仅有退款时没有原始支出，切到扣除退款后才有负数分类。
            compose.onNodeWithContentDescription("统计").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("statsList").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("statsList").performScrollToNode(hasTestTag("categoryBreakdown"))
            compose.onNodeWithTag("category-支出占比").assertIsSelected()
            compose.onNodeWithText("餐饮").assertDoesNotExist()
            compose.onNodeWithTag("category-扣除退款").performScrollTo().performClick()
            compose.onNodeWithText("餐饮").assertExists()
            compose.onNodeWithText("−¥10.25").assertExists()
            val entry = runBlocking { repo.observeEntries(0, Long.MAX_VALUE).first().single() }
            assertTrue(entry.isRefund)
        } finally { db.close() }
    }

    @Test fun categoriesCanBeAddedDeletedAndReactivated() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).addCallback(LEDGER_CREATE_CALLBACK).build(); val repo = LedgerRepository(db)
        try {
            runBlocking { repo.observeCategories().first() }
            compose.setContent { QingjiTheme { LabelScreen(initialTab = LabelTab.Category, suppliedLedgerRepository = repo) } }
            compose.onNodeWithContentDescription("新建类别").performClick()
            compose.onNodeWithTag("labelNameInput").performTextInput("旅行")
            closeSoftKeyboard()
            compose.onNodeWithTag("labelNameConfirm").performClick()
            compose.waitUntil(5000) { runBlocking { repo.observeCategories().first().any { it.name == "旅行" } } }
            val id = runBlocking { repo.observeCategories().first().first { it.name == "旅行" }.id }
            compose.onNode(hasContentDescription("更多操作：旅行") and hasAnyAncestor(hasTestTag("categoryRow-$id"))).performScrollTo().performClick()
            compose.onNodeWithText("删除类别").performClick()
            compose.confirmDeletion()
            compose.waitUntil(5000) { runBlocking { repo.observeCategories().first().first { it.id == id }.isDeleted } }
            compose.onNodeWithContentDescription("新建类别").performClick()
            compose.onNodeWithTag("labelNameInput").performTextInput("旅行")
            closeSoftKeyboard()
            compose.onNodeWithTag("labelNameConfirm").performClick()
            compose.waitUntil(5000) { runBlocking { !repo.observeCategories().first().first { it.id == id }.isDeleted } }
        } finally { db.close() }
    }

    @Test fun categoryCanBeRenamedFromManagement() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).addCallback(LEDGER_CREATE_CALLBACK).build()
        val repo = LedgerRepository(db)
        try {
            val id = runBlocking { repo.addCategory("旅行") }
            compose.setContent { QingjiTheme { LabelScreen(initialTab = LabelTab.Category, suppliedLedgerRepository = repo) } }
            val rowMenu = hasContentDescription("更多操作：旅行") and hasAnyAncestor(hasTestTag("categoryRow-$id"))
            compose.waitUntil(5000) { compose.onAllNodes(rowMenu).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(rowMenu).performScrollTo().performClick()
            compose.onNodeWithText("修改类别").performClick()
            compose.onNode(hasSetTextAction() and hasText("旅行")).performTextReplacement("出行")
            closeSoftKeyboard()
            compose.onNodeWithText("保存名称").performClick()
            compose.waitUntil(5000) { runBlocking { repo.observeCategories().first().first { it.id == id }.name == "出行" } }
        } finally { db.close() }
    }

    @Test fun trendChartFollowsMetricGrainAndRange() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).addCallback(LEDGER_CREATE_CALLBACK).build()
        val repo = LedgerRepository(db)
        val now = cn.jkp.qingji.domain.time.SystemTimeProvider.nowMillis()
        try {
            runBlocking {
                val category = repo.observeCategories().first().first().id
                repo.save(null, LedgerInput("expense", false, "12.34", category, "午餐", now))
                repo.save(null, LedgerInput("income", false, "50.00", category, "报销", now))
            }
            compose.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
            // The chart lives on its own page now, behind the bar-chart icon in the bill header:
            // the entry is an icon, not the word 「统计」 repeated in the header it opens.
            compose.onNodeWithContentDescription("统计").assertExists()
            compose.onNodeWithText("统计").assertDoesNotExist()
            compose.onNodeWithContentDescription("统计").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("trendChart").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("trendCard").assertExists()
            compose.onNodeWithText("选择").assertDoesNotExist()
            compose.onNodeWithTag("trend-metric-支出").assertIsSelected()
            compose.onNodeWithText("支出 ¥12.34").assertExists()
            compose.onNodeWithTag("trend-metric-结余").performClick()
            compose.onNodeWithText("结余 +¥37.66").assertExists()
            compose.onNodeWithTag("trend-metric-收支对比").performClick()
            compose.onNodeWithText("支出 ¥12.34").assertExists()
            compose.onNodeWithText("收入 ¥50.00").assertExists()
            compose.onNodeWithTag("trend-metric-收入").performClick()
            compose.onNodeWithText("收入 ¥50.00").assertExists()
            compose.onNodeWithTag("trend-grain").performClick()
            compose.onNodeWithTag("trend-grain-按周").performClick()
            compose.onNodeWithTag("trendChart").assertExists()
            fun choose(label: String) {
                compose.onNodeWithTag("trend-range").performClick()
                compose.onNodeWithTag("trend-range-$label").performClick()
                compose.waitUntil(5000) { compose.onAllNodesWithTag("trendChart").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("trend-grain").performClick()
            }
            choose("近 7 天")
            compose.onNodeWithTag("trend-grain-按周").assertDoesNotExist()
            compose.onNodeWithTag("trend-grain-按天").performClick()
            choose("近一年")
            compose.onNodeWithTag("trend-grain-按天").assertDoesNotExist()
            compose.onNodeWithTag("trend-grain-按月").performClick()
            compose.onNodeWithTag("trendScope").assertExists()
            compose.onNodeWithTag("trendReadout").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("statDetails").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("报销", substring = true).assertExists()
            compose.onNodeWithText("午餐", substring = true).assertDoesNotExist()
        } finally { db.close() }
    }

    @Test fun categoryBreakdownExpandsInPlace() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).addCallback(LEDGER_CREATE_CALLBACK).build()
        val repo = LedgerRepository(db)
        val now = cn.jkp.qingji.domain.time.SystemTimeProvider.nowMillis()
        try {
            runBlocking {
                // Seven default categories plus three, so the card has to fold at five rows.
                val ids = repo.observeCategories().first().map { it.id } + (1..3).map { repo.addCategory("测试类别$it") }
                ids.forEachIndexed { index, id ->
                    repo.save(null, LedgerInput("expense", false, "${index + 1}.00", id, "记录$index", now))
                }
            }
            compose.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
            compose.onNodeWithContentDescription("统计").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("statsList").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("statsList").performScrollToNode(hasTestTag("categoryToggle"))
            compose.onNodeWithText("展开全部 10 项").assertExists()
            // Biggest row is on screen, the smallest stay folded away.
            compose.onNodeWithText("¥10.00").assertExists()
            compose.onNodeWithText("¥1.00").assertDoesNotExist()
            compose.onNodeWithTag("categoryToggle").performScrollTo().performClick()
            compose.onNodeWithText("收起").assertExists()
            compose.onNodeWithText("¥1.00").assertExists()
            compose.onNodeWithTag("categoryToggle").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("展开全部 10 项").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("¥1.00").assertDoesNotExist()
        } finally { db.close() }
    }

    @Test fun createEditUndoDraftRestorationAndExpiry() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-ledger-ui-${UUID.randomUUID()}.db"
        val db = Room.databaseBuilder(context, QingjiDatabase::class.java, name).addCallback(LEDGER_CREATE_CALLBACK).build()
        val repo = LedgerRepository(db)
        val restore = StateRestorationTester(compose)
        try {
            runBlocking { repo.observeCategories().first() }
            restore.setContent { QingjiTheme { LedgerScreen(suppliedRepository = repo) } }
            compose.onNodeWithContentDescription("新增账目").performClick()
            compose.onNodeWithText("取消编辑").assertDoesNotExist()
            compose.onNodeWithText("选择").assertDoesNotExist()
            compose.onNodeWithContentDescription("删除账目").assertDoesNotExist()
            compose.onNodeWithContentDescription("统计").assertDoesNotExist()
            compose.onNodeWithText("金额（元）").performTextInput("12.34")
            closeSoftKeyboard()
            restore.emulateSavedInstanceStateRestore()
            compose.onNodeWithText("12.34").assertExists()
            compose.onNodeWithText("保存账目").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("−¥12.34").fetchSemanticsNodes().isNotEmpty() }
            // 结余 carries the same sign as the row now, so scope the click to the tappable row.
            compose.onAllNodesWithText("−¥12.34").filterToOne(hasClickAction()).performClick()
            compose.onNodeWithText("取消编辑").assertDoesNotExist()
            compose.onNodeWithText("选择").assertDoesNotExist()
            compose.onNodeWithContentDescription("统计").assertDoesNotExist()
            val title = compose.onNodeWithText("编辑账目").fetchSemanticsNode().boundsInRoot
            val delete = compose.onNodeWithContentDescription("删除账目").assertIsDisplayed()
                .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
                .fetchSemanticsNode().boundsInRoot
            val save = compose.onNodeWithText("保存").assertIsNotEnabled().fetchSemanticsNode().boundsInRoot
            assertEquals(title.center.y, delete.center.y, 1f)
            assertTrue(title.right <= delete.left)
            assertTrue(save.top >= delete.bottom && save.center.y > title.center.y)
            compose.onNodeWithContentDescription("金额（元）").performTextReplacement("20")
            closeSoftKeyboard()
            compose.onNodeWithText("保存").assertIsEnabled().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("−¥20.00").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("−¥20.00").filterToOne(hasClickAction()).performClick()
            compose.onNodeWithContentDescription("删除账目").performClick()
            compose.confirmDeletion()
            compose.awaitUndo()
            compose.onNodeWithText("撤销").assertExists()
            compose.onNodeWithContentDescription("统计").assertIsDisplayed()
            compose.onNodeWithContentDescription("删除账目").assertDoesNotExist()
            restore.emulateSavedInstanceStateRestore()
            compose.onNodeWithText("撤销").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("−¥20.00").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("−¥20.00").filterToOne(hasClickAction()).performClick()
            compose.onNodeWithContentDescription("删除账目").performClick()
            compose.confirmDeletion()
            compose.awaitUndo()
            compose.waitUntil(7000) { compose.onAllNodesWithText("撤销").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("还没有账目").assertExists()
            assertEquals(0L, runBlocking { repo.observeTotals(0, Long.MAX_VALUE).first().count })
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
