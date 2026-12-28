package cn.jkp.qingji

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import cn.jkp.qingji.ui.components.QingjiSnackbarHost
import cn.jkp.qingji.ui.components.deletion.DeleteController
import cn.jkp.qingji.ui.components.deletion.DeleteFeedback
import cn.jkp.qingji.ui.tasks.*
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PostponeFeedbackTest {
    @get:Rule val compose = createComposeRule()
    private val undone = mutableListOf<Long>()

    private fun show(dark: Boolean = false, fail: Boolean = false) {
        val initial = listOf(TaskSample(1, "买菜", "已逾期", "昨天"), TaskSample(2, "寄快递", "已逾期", "昨天"))
        compose.setContent {
            var rows by remember { mutableStateOf(initial) }
            QingjiTheme(darkTheme = dark) {
                TasksScreen(
                    state = remember { TasksState(emptyList()) }, tasks = rows,
                    onPostponeOne = { task, _, _, _ ->
                        if (fail) null else {
                            rows = rows.filterNot { it.id == task.id }
                            val undo: suspend () -> Boolean = { undone.add(task.id) }
                            undo
                        }
                    },
                    onPostpone = { rows = emptyList(); 2 },
                    onUndoPostponeAll = { rows = initial; true },
                )
            }
        }
        compose.onNodeWithText("已逾期").performClick()
    }

    private fun move(title: String) {
        compose.onNodeWithContentDescription("推迟：$title").performClick()
        compose.onNodeWithText("明天").performClick()
    }

    @Test fun sameTargetRestartsTimeoutAndUndoUsesLatestTask() {
        show()
        move("买菜")
        compose.onNodeWithText("已移至明天").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_400)
        move("寄快递")
        compose.mainClock.advanceTimeBy(1_200)
        compose.onNodeWithText("撤销").performClick()
        compose.onNodeWithText("已撤销").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(2L), undone) }
        compose.mainClock.advanceTimeBy(1_800)
        compose.onNodeWithText("已撤销").assertDoesNotExist()
        compose.onNodeWithText("撤销").assertDoesNotExist()
    }

    @Test fun singleExpiresAfterTwoSeconds() {
        show()
        move("买菜")
        compose.onNodeWithText("已移至明天").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_300)
        compose.onNodeWithText("撤销").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("撤销").assertDoesNotExist()
    }

    @Test fun batchExpiresAfterTwoSecondsAndHasNoViewAction() {
        show(dark = true)
        compose.onNodeWithText("全部推迟到今天").performClick()
        compose.onNodeWithText("2 项已移至今天").assertIsDisplayed().assertHasNoClickAction()
        compose.mainClock.advanceTimeBy(1_300)
        compose.onNodeWithText("撤销").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("撤销").assertDoesNotExist()
    }

    @Test fun swipeDownClosesWithoutUndoOrNavigation() {
        show(dark = true)
        move("买菜")
        compose.onNodeWithText("已移至明天").assertHasClickAction().performTouchInput { swipeDown() }
        compose.onNodeWithText("撤销").assertDoesNotExist()
        compose.onNodeWithContentDescription("推迟：寄快递").assertIsDisplayed()
        compose.runOnIdle { check(undone.isEmpty()) }
    }

    @Test fun deleteAndPostponeNoticesStaySeparate() {
        compose.setContent {
            val rows = remember { listOf(TaskSample(1, "买菜", "已逾期", "昨天"), TaskSample(2, "寄快递", "已逾期", "昨天")) }
            val feedback = remember { DeleteFeedback() }
            val store = sampleDeletions(rows, { true }, { true })
            val scope = rememberCoroutineScope()
            val controller = remember { DeleteController(store, feedback, scope) }
            LaunchedEffect(store) { feedback.deleted(store, store.prepare(setOf(1L))) {} }
            QingjiTheme {
                Box {
                    TasksScreen(remember { TasksState(rows.drop(1)) }, controller = controller,
                        onPostponeOne = { _, _, _, _ -> { true } })
                    feedback.Notices(Modifier.align(Alignment.BottomCenter))
                }
            }
        }
        compose.onNodeWithText("已逾期").performClick()
        move("寄快递")
        val moved = compose.onNodeWithText("已移至明天").getBoundsInRoot()
        val deleted = compose.onNodeWithText("已删除待办").getBoundsInRoot()
        check(moved.bottom < deleted.top) { "推迟 $moved 与删除 $deleted 重叠" }
        compose.onAllNodesWithText("撤销").assertCountEquals(2)
    }

    @Test fun failureHasNoUndoAndDisappearsAfterFourSeconds() {
        show(fail = true)
        move("买菜")
        compose.onNodeWithText("推迟失败：待办已不存在").assertIsDisplayed()
        compose.onNodeWithText("撤销").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(3_300)
        compose.onNodeWithText("推迟失败：待办已不存在").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("推迟失败：待办已不存在").assertDoesNotExist()
    }

    @Test fun postponeToastRendersAcrossAllUiPacksLightAndDark() {
        val packState = mutableStateOf(AppUiPacks.all.first())
        val darkState = mutableStateOf(false)
        compose.setContent {
            val pack = packState.value
            val dark = darkState.value
            QingjiTheme(darkTheme = dark, spec = pack.themeSpec(dark), overrides = pack.componentOverrides) {
                TasksScreen(
                    state = remember { TasksState(emptyList()) },
                    tasks = listOf(TaskSample(1, "买菜", "已逾期", "昨天")),
                    onPostponeOne = { _, _, _, _ -> { true } },
                )
            }
        }
        compose.onNodeWithText("已逾期").performClick()
        AppUiPacks.all.forEach { pack ->
            listOf(false, true).forEach { dark ->
                compose.runOnIdle {
                    packState.value = pack
                    darkState.value = dark
                }
                move("买菜")
                compose.onNodeWithText("已移至明天").assertIsDisplayed()
                compose.onNodeWithText("撤销").assertIsDisplayed()
                compose.onNodeWithTag("postpone_feedback_error_dot").assertDoesNotExist()
            }
        }
    }

    @Test fun validationErrorShowsErrorIndicatorAndClearsOnSuccess() {
        var shouldThrow by mutableStateOf(true)
        val dawn = AppUiPacks.resolve(cn.jkp.qingji.ui.packs.dawn.DAWN_CLASSIC_UI_PACK_ID)
        compose.setContent {
            QingjiTheme(darkTheme = true, spec = dawn.themeSpec(true), overrides = dawn.componentOverrides) {
                TasksScreen(
                    state = remember { TasksState(emptyList()) },
                    tasks = listOf(TaskSample(1, "测试校园卡充值", "已逾期", "昨天")),
                    onPostponeOne = { _, _, _, _ ->
                        if (shouldThrow) throw IllegalArgumentException("时间已变化，请重新选择")
                        val undo: suspend () -> Boolean = { true }
                        undo
                    },
                )
            }
        }
        compose.onNodeWithText("已逾期").performClick()
        move("测试校园卡充值")
        compose.onNodeWithText("时间已变化，请重新选择").assertIsDisplayed()
        compose.onNodeWithText("撤销").assertDoesNotExist()
        compose.onNodeWithTag("postpone_feedback_error_dot").assertIsDisplayed()
        shouldThrow = false
        move("测试校园卡充值")
        compose.onNodeWithText("已移至明天").assertIsDisplayed()
        compose.onNodeWithText("撤销").assertIsDisplayed()
        compose.onNodeWithTag("postpone_feedback_error_dot").assertDoesNotExist()
    }

    @Test fun postponedPastSlotStillSucceedsWithGentleNoticeAndUndo() {
        val today = java.time.LocalDate.of(2026, 12, 26)
        val schedule = cn.jkp.qingji.domain.task.TaskSchedule.parse("2026-12-25", "00:00", "2026-12-25", "00:00")
        compose.setContent {
            QingjiTheme(darkTheme = true) {
                TasksScreen(
                    state = remember { TasksState(emptyList()) },
                    tasks = listOf(TaskSample(1, "早间例会", "已逾期", "昨天", schedule = schedule)),
                    today = today,
                    onPostponeOne = { _, _, _, _ ->
                        val undo: suspend () -> Boolean = { true }
                        undo
                    },
                )
            }
        }
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithContentDescription("推迟：早间例会").performClick()
        compose.onNodeWithText("今天（全天）").assertIsDisplayed()
        compose.onNodeWithText("今天").performClick()
        compose.onNodeWithText("已移至今天 00:00（该时段已过）").assertIsDisplayed()
        compose.onNodeWithText("撤销").assertIsDisplayed()
        compose.onNodeWithTag("postpone_feedback_error_dot").assertDoesNotExist()
    }

    @Test fun snackbarHostRendersAcrossLightAndDarkWithAction() {
        var dark by mutableStateOf(true)
        var acted = false
        lateinit var host: SnackbarHostState
        lateinit var scope: kotlinx.coroutines.CoroutineScope
        val dawn = AppUiPacks.resolve(cn.jkp.qingji.ui.packs.dawn.DAWN_CLASSIC_UI_PACK_ID)
        compose.setContent {
            host = remember { SnackbarHostState() }
            scope = rememberCoroutineScope()
            QingjiTheme(darkTheme = dark, spec = dawn.themeSpec(dark), overrides = dawn.componentOverrides) {
                QingjiSnackbarHost(host)
            }
        }
        compose.runOnIdle {
            scope.launch {
                val result = host.showSnackbar("标题不能为空", actionLabel = "知道了")
                acted = result == androidx.compose.material3.SnackbarResult.ActionPerformed
            }
        }
        compose.onNodeWithText("标题不能为空").assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        compose.runOnIdle {
            assertTrue(acted)
            dark = false
        }
        compose.runOnIdle { scope.launch { host.showSnackbar("记录已变化或撤销已过期") } }
        compose.onNodeWithText("记录已变化或撤销已过期").assertIsDisplayed()
    }
}
