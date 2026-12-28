package cn.jkp.qingji

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.TimePreset
import cn.jkp.qingji.domain.task.PeriodKind
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.ui.chat.ChatComposer
import cn.jkp.qingji.ui.search.ScopedSearchBar
import cn.jkp.qingji.ui.search.SearchChip
import cn.jkp.qingji.ui.search.SearchFilterRow
import cn.jkp.qingji.ui.tasks.RepeatEditor
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ActionIconsTest {
    @get:Rule val compose = createComposeRule()

    private fun action(label: String) = compose.onNodeWithContentDescription(label)
        .assertIsDisplayed().assertHasClickAction()
        .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)

    @Test fun sendAndStopInvokeOnlyTheCurrentAction() {
        val sent = mutableListOf<String>()
        var stops = 0
        compose.setContent {
            var busy by remember { mutableStateOf(false) }
            QingjiTheme {
                ChatComposer(
                    readDraft = { "  你好  " }, onDraftChange = {}, busy = busy,
                    canSend = !busy, hasPendingInteraction = false,
                    onSend = { sent.add(it); busy = true }, onStop = { stops++; busy = false },
                )
            }
        }
        action("发送").performClick()
        compose.onNodeWithContentDescription("发送").assertDoesNotExist()
        // 共用同一按钮的发送和停止使用系统双击间隔防误触。
        android.os.SystemClock.sleep(android.view.ViewConfiguration.getDoubleTapTimeout() + 1L)
        action("停止").performClick()
        action("发送").assertIsEnabled()
        assertEquals(listOf("你好"), sent)
        assertEquals(1, stops)
    }

    @Test fun clearButtonsAreIndependentOfOpeningTheFilter() {
        var opened = 0
        compose.setContent {
            val query = rememberTextFieldState("车票")
            var selected by remember { mutableStateOf(true) }
            QingjiTheme(darkTheme = true) {
                Column(Modifier.width(320.dp)) {
                    ScopedSearchBar(query, remember { FocusRequester() }, {}, {}, "搜索待办、账目、想法")
                    SearchChip(if (selected) "本月" else "时间", selected, { opened++ },
                        { selected = false }, Modifier.width(96.dp))
                }
            }
        }
        action("清空关键词").performClick()
        compose.onNodeWithContentDescription("清空关键词").assertDoesNotExist()
        action("移除本月").performTouchInput { click() }
        compose.onNodeWithContentDescription("移除本月").assertDoesNotExist()
        assertEquals(0, opened)
        compose.onNodeWithText("时间").performClick()
        assertEquals(1, opened)
    }

    @Test fun narrowLedgerFiltersStayAccessibleWhenCleared() {
        compose.setContent {
            var filters by remember { mutableStateOf(SearchFilters(time = TimeFilter(TimePreset.TODAY))) }
            QingjiTheme {
                Column(Modifier.width(320.dp)) {
                    SearchFilterRow(filters, cn.jkp.qingji.domain.search.SearchKind.LEDGER) { filters = it }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("今天", useUnmergedTree = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { check(it(layouts)) }
        val label = layouts.single()
        assertEquals("今天".length, label.getLineEnd(0, visibleEnd = true))
        check(!label.isLineEllipsized(0))
        val amount = compose.onNodeWithText("金额")
        amount.assertIsDisplayed()
        action("移除今天").performClick()
        compose.onNodeWithText("时间").assertIsDisplayed()
        amount.assertIsDisplayed()
        compose.onNodeWithText("状态").assertDoesNotExist()
    }

    @Test fun weeklyQuotaCannotGoBelowOne() {
        val day = LocalDate.of(2026, 12, 19)
        compose.setContent {
            var raw by remember { mutableStateOf<String?>(RepeatRule(PeriodKind.WEEKLY, day, quota = 1).encode()) }
            QingjiTheme { Column { RepeatEditor(raw, day, "") { raw = it } } }
        }
        action("减少次数").assertIsNotEnabled()
        action("增加次数").performClick()
        compose.onNodeWithText("每周 2 次").assertIsDisplayed()
        action("减少次数").performClick()
        action("减少次数").assertIsNotEnabled()
    }

    @Test fun removingOneTimeKeepsTheOtherTimeAndEndDate() {
        val day = LocalDate.of(2026, 12, 19)
        val rule = RepeatRule(PeriodKind.DAILY, day, times = setOf(LocalTime.NOON, LocalTime.of(18, 0)), end = day)
        compose.setContent {
            var raw by remember { mutableStateOf<String?>(rule.encode()) }
            QingjiTheme { Column { RepeatEditor(raw, day, "") { raw = it } } }
        }
        compose.onNodeWithContentDescription("移除时刻 12:00").performClick()
        compose.onNodeWithText("12:00").assertDoesNotExist()
        compose.onNodeWithContentDescription("移除结束日").performClick()
        compose.onNodeWithText("添加结束日").assertIsDisplayed()
        compose.onNodeWithText("18:00").assertIsDisplayed()
    }

    @Test fun repeatEditorPicksPeriodFromBottomSheetAndMarksSelection() {
        val day = LocalDate.of(2026, 12, 19)
        var raw: String? = null
        compose.setContent {
            var state by remember { mutableStateOf<String?>(null) }
            QingjiTheme { Column { RepeatEditor(state, day, "") { state = it; raw = it } } }
        }
        val inSheet = hasAnyAncestor(hasTestTag("optionSheet"))
        compose.onNodeWithText("不重复").performClick()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("每周") and inSheet).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("不重复") and inSheet).assertIsSelected()
        compose.onNode(hasText("每周") and inSheet).performClick()
        compose.waitUntil(5000) { compose.onAllNodes(hasTestTag("optionSheet")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("重复星期（默认周一）").assertIsDisplayed()
        assertEquals(RepeatRule(PeriodKind.WEEKLY, day).encode(), raw)
        compose.onNodeWithText("每周").performClick()
        compose.waitUntil(5000) { compose.onAllNodes(hasText("不重复") and inSheet).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("每周") and inSheet).assertIsSelected()
        compose.onNode(hasText("不重复") and inSheet).performClick()
        compose.waitUntil(5000) { compose.onAllNodes(hasTestTag("optionSheet")).fetchSemanticsNodes().isEmpty() }
        assertEquals(null, raw)
    }
}
