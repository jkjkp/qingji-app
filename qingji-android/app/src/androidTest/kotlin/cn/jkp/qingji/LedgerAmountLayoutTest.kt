package cn.jkp.qingji

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.data.ledger.LedgerTotals
import cn.jkp.qingji.ui.ledger.LedgerAmount
import cn.jkp.qingji.ui.ledger.LedgerMonthSummary
import cn.jkp.qingji.ui.ledger.LedgerRow
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LedgerAmountLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun layoutOf(label: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true)
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        return layouts.single()
    }

    private fun assertWholeLine(label: String): TextLayoutResult {
        val result = layoutOf(label)
        assertEquals(label, 1, result.lineCount)
        assertEquals(label, label.length, result.getLineEnd(0))
        assertFalse(label, result.isLineEllipsized(0))
        return result
    }

    @Test fun amountSymbolsUseSmallerSpansAndTabularFigures() {
        compose.setContent { QingjiTheme { LedgerAmount(123456789L, income = false) } }
        val label = "−¥1,234,567.89"
        val result = assertWholeLine(label)
        assertEquals("tnum", result.layoutInput.style.fontFeatureSettings)
        val spans = result.layoutInput.text.spanStyles
        assertEquals(12f, spans.first { it.start == 0 }.item.fontSize.value, 0.001f)
        assertEquals(10.5f, spans.first { it.start == 1 }.item.fontSize.value, 0.001f)
        assertEquals(12.9f, spans.first { it.start == label.indexOf('.') }.item.fontSize.value, 0.001f)
    }

    @Test fun summaryColumnsShrinkForLongAmountsWithoutEllipsis() {
        compose.setContent {
            QingjiTheme {
                Box(Modifier.width(347.dp).padding(16.dp)) {
                    LedgerMonthSummary(
                        LedgerTotals(expense = 123456789L, income = 23456789L, net = -99999999L, count = 2),
                    )
                }
            }
        }
        assertWholeLine("¥1,234,567.89")
        assertWholeLine("¥234,567.89")
        assertWholeLine("−¥999,999.99")
        val expenseTop = compose.onNodeWithText("支出").getUnclippedBoundsInRoot().top
        val incomeTop = compose.onNodeWithText("收入").getUnclippedBoundsInRoot().top
        assertEquals("三栏仍并排", expenseTop, incomeTop)
    }

    @Test fun hugeSummaryTotalsFallBackToStackedRows() {
        compose.setContent {
            QingjiTheme {
                Box(Modifier.width(347.dp).padding(16.dp)) {
                    LedgerMonthSummary(
                        LedgerTotals(
                            expense = 1234567890123L,
                            income = 987654321098L,
                            net = -246913569025L,
                            count = 2,
                        ),
                    )
                }
            }
        }
        assertWholeLine("¥12,345,678,901.23")
        assertWholeLine("¥9,876,543,210.98")
        assertWholeLine("−¥2,469,135,690.25")
        val expenseTop = compose.onNodeWithText("支出").getUnclippedBoundsInRoot().top
        val incomeTop = compose.onNodeWithText("收入").getUnclippedBoundsInRoot().top
        assertTrue("放不下时应纵向逐行", incomeTop > expenseTop)
    }

    @Test fun hugeRowAmountMovesBelowTitleAndKeepsTitle() {
        val entry = LedgerEntryEntity(
            id = 1L, entryType = "expense", amountFen = 1234567890123456L, categoryId = 1L,
            note = "大额支出备注", occurredTime = 1_700_000_000_000L, createTime = 0L, updateTime = 0L,
            title = "大额消费",
        )
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                QingjiTheme {
                    Box(Modifier.width(347.dp)) {
                        LedgerRow(entry, "餐饮", ZoneId.of("Asia/Shanghai"), selected = false)
                    }
                }
            }
        }
        val label = "−¥12,345,678,901,234.56"
        assertWholeLine(label)
        val title = compose.onNodeWithText("大额消费").getUnclippedBoundsInRoot()
        val amount = compose.onNodeWithText(label).getUnclippedBoundsInRoot()
        assertTrue("金额应换到标题下方", amount.top >= title.bottom)
    }

    @Test fun normalRowKeepsAmountInlineAtLargeFontScale() {
        val entry = LedgerEntryEntity(
            id = 1L, entryType = "expense", amountFen = 9876543210L, categoryId = 1L,
            note = "通勤", occurredTime = 1_700_000_000_000L, createTime = 0L, updateTime = 0L,
            title = "地铁月卡",
        )
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                QingjiTheme {
                    Column(Modifier.width(347.dp)) {
                        LedgerRow(entry, "交通", ZoneId.of("Asia/Shanghai"), selected = false)
                    }
                }
            }
        }
        val label = "−¥98,765,432.10"
        assertWholeLine(label)
        val title = compose.onNodeWithText("地铁月卡").getUnclippedBoundsInRoot()
        val amount = compose.onNodeWithText(label).getUnclippedBoundsInRoot()
        assertTrue("正常行金额仍在右侧", amount.left >= title.right)
    }
}
