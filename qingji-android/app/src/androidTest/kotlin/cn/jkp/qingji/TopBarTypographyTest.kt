package cn.jkp.qingji

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.data.task.TaskWeek
import cn.jkp.qingji.data.task.WeekSummary
import cn.jkp.qingji.ui.chat.ChatTopBar
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiNavigationBar
import cn.jkp.qingji.ui.components.QingjiNavigationItem
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.deletion.Entry
import cn.jkp.qingji.ui.components.deletion.Header
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.ideas.IdeaScreen
import cn.jkp.qingji.ui.ledger.LedgerAmount
import cn.jkp.qingji.ui.ledger.LedgerScreen
import cn.jkp.qingji.ui.mine.MineHead
import cn.jkp.qingji.ui.tasks.SectionHead
import cn.jkp.qingji.ui.tasks.StatusTabs
import cn.jkp.qingji.ui.tasks.TasksHeader
import cn.jkp.qingji.ui.tasks.week.MonthGrid
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TopBarTypographyTest {
    @get:Rule val compose = createComposeRule()

    private fun checkText(
        label: String,
        weight: FontWeight = FontWeight.SemiBold,
        size: TextUnit = 20.sp,
        height: TextUnit = 28.sp,
    ) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val result = layouts.single()
        with(result.layoutInput.style) {
            assertEquals(label, size, fontSize)
            assertEquals(label, height, lineHeight)
            assertEquals(label, weight, fontWeight)
        }
        // 语义树按最大约束重建段落，短文本的段落宽度可能大于节点。逐行核对实际文字范围。
        assertFalse(label, result.didOverflowHeight)
        assertEquals(label, label.length, result.getLineEnd(result.lineCount - 1))
        repeat(result.lineCount) { line ->
            assertFalse(label, result.isLineEllipsized(line))
            assertTrue(label, result.getLineLeft(line) >= 0 && result.getLineRight(line) <= result.size.width)
        }
    }

    @Test fun rootPagesKeepDefaultTitles() {
        compose.setContent {
            QingjiTheme {
                Column(Modifier.width(320.dp)) {
                    TasksHeader({}, {}, false, {})
                    MineHead {}
                    ChatTopBar("对话", false, rememberLazyListState(), {}, {})
                }
            }
        }
        listOf("待办", "我的", "对话").forEach { checkText(it) }
    }

    private fun checkListBar(title: String) {
        checkText(title, size = 18.sp)
        checkText("选择", FontWeight.Medium, 14.sp, 20.sp)
        compose.onNodeWithText("选择").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("多选").assertDoesNotExist()
    }

    @Test fun ideaListUsesCompactTitleAndEditorKeepsDefault() {
        compose.setContent { QingjiTheme { IdeaScreen(Modifier.width(320.dp)) } }
        checkListBar("想法")
        compose.onNodeWithContentDescription("新增想法").performClick()
        checkText("想法")
        compose.onNodeWithText("选择").assertDoesNotExist()
    }

    @Test fun ledgerListUsesCompactTitleAndStatsKeepDefault() {
        compose.setContent { QingjiTheme { LedgerScreen(Modifier.width(320.dp)) } }
        checkListBar("账单")
        compose.onNodeWithContentDescription("统计").performClick()
        checkText("统计")
        compose.onNodeWithText("选择").assertDoesNotExist()
    }

    private fun checkSelectionHeader(count: Int, action: String) {
        checkText("已选择 $count 项", FontWeight.SemiBold, 14.sp, 20.sp)
        checkText("取消", FontWeight.Medium, 14.sp, 20.sp)
        checkText(action, FontWeight.Medium, 14.sp, 20.sp)
        for (label in listOf("取消", action)) {
            compose.onNodeWithText(label).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        // 习惯布局：全选/全不选在左，取消在右。
        val toggle = compose.onNodeWithText(action).fetchSemanticsNode().boundsInRoot
        val cancel = compose.onNodeWithText("取消").fetchSemanticsNode().boundsInRoot
        assertTrue("$action left ${toggle.left} vs cancel ${cancel.left}", toggle.left < cancel.left)
        val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
        assertTrue("$action center ${toggle.center.x} should be on left half", toggle.center.x < width / 2)
        assertTrue("cancel center ${cancel.center.x} should be on right half", cancel.center.x > width / 2)
    }

    @Test fun taskTabAndSelectionHeaderUseLabelSize() {
        val selection = Selection()
        compose.setContent {
            QingjiTheme {
                Column(Modifier.width(320.dp)) {
                    if (selection.active) selection.Header(setOf(1L))
                    else StatusTabs(1, 0, 0, "doing", selection) {}
                }
            }
        }
        checkText("进行中", FontWeight.Medium, 16.sp, 24.sp)
        checkText("1", FontWeight.Normal, 11.sp, 14.sp)
        checkText("多选", FontWeight.Medium, 14.sp, 20.sp)
        compose.onNodeWithText("多选").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        checkSelectionHeader(0, "全选")
        compose.onNodeWithText("全选").performClick()
        checkSelectionHeader(1, "全不选")
        compose.onNodeWithText("全不选").performClick()
        checkSelectionHeader(0, "全选")
    }

    @Test fun rowAmountsAndBottomNavigationKeepTheirOriginalSizes() {
        compose.setContent {
            QingjiTheme {
                Column(Modifier.width(320.dp)) {
                    LedgerAmount(1234L, income = false)
                    QingjiNavigationBar(listOf(
                        QingjiNavigationItem("待办", {}, {}, selected = true),
                        QingjiNavigationItem("我的", {}, {}, selected = false),
                    ))
                }
            }
        }
        checkText("−¥12.34", FontWeight.Medium, 15.sp, 24.sp)
        checkText("待办", FontWeight.Medium, 12.sp, 16.sp)
        checkText("我的", FontWeight.Normal, 12.sp, 16.sp)
    }

    @Test fun sectionAndCalendarOnlyEmphasizeTodayInTheGrid() {
        val today = LocalDate.of(2026, 12, 1)
        compose.setContent {
            QingjiTheme {
                Column(Modifier.width(320.dp)) {
                    SectionHead("今天", 3, false) {}
                    MonthGrid(listOf(today, today.plusDays(1)), today, TaskWeek(emptyMap(), WeekSummary(0, 0, 0))) {}
                }
            }
        }
        checkText("今天", FontWeight.Medium, 15.sp, 22.sp)
        checkText("  3", FontWeight.Normal, 12.sp, 16.sp)
        checkText("一", FontWeight.Normal, 12.sp, 16.sp)
        checkText("1", FontWeight.SemiBold, 15.sp, 22.sp)
        checkText("2", FontWeight.Normal, 15.sp, 22.sp)
    }

    @Test fun narrowCategoryListAndLargeFontsKeepTheCountAndAllActions() {
        val selection = Selection()
        val loaded = (1L..30L).toSet()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                QingjiTheme {
                    Column(Modifier.width(320.dp)) {
                        if (selection.active) selection.Header(loaded)
                        else QingjiTopBar("记账类别管理", navigation = { QingjiBackButton {} },
                            actions = { selection.Entry(true) })
                    }
                }
            }
        }
        checkText("记账类别管理")
        checkText("多选", FontWeight.Medium)
        compose.onNodeWithText("多选").performClick()
        checkSelectionHeader(0, "全选")
        compose.onNodeWithText("全选").performClick()
        checkSelectionHeader(30, "全不选")
        compose.onNodeWithText("取消").performClick()
        checkText("记账类别管理")
    }
}
