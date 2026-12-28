package cn.jkp.qingji

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.ui.tasks.TaskSample
import cn.jkp.qingji.ui.tasks.TasksScreen
import cn.jkp.qingji.ui.tasks.TasksState
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskSectionsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun statusTabsKeepWidthWhenCountDigitsChange() {
        val items = List(10) { index -> TaskSample(index + 1L, "示例待办${index + 1}", "今天", "") } +
            TaskSample(11L, "已完成的示例", "今天", "", done = true)
        compose.setContent {
            var rows by remember { mutableStateOf(items) }
            QingjiTheme {
                TasksScreen(
                    state = remember { TasksState(emptyList()) }, tasks = rows,
                    onUpdate = { updated -> rows = rows.map { if (it.id == updated.id) updated else it } },
                )
            }
        }
        val doingWidth = compose.onNodeWithText("进行中").getBoundsInRoot().width
        val doneLeft = compose.onNodeWithText("已完成").getBoundsInRoot().left
        compose.onNodeWithContentDescription("完成：示例待办1").performClick()
        compose.onNodeWithText("进行中").assertIsDisplayed()
        assertEquals(doingWidth.value, compose.onNodeWithText("进行中").getBoundsInRoot().width.value, 0.01f)
        assertEquals(doneLeft.value, compose.onNodeWithText("已完成").getBoundsInRoot().left.value, 0.01f)
    }

    /** 已完成标签不展示计数，进行中计数照常显示。 */
    @Test fun doneTabHidesCount() {
        val rows = listOf(TaskSample(1L, "已完成的示例", "今天", "", done = true))
        compose.setContent {
            QingjiTheme { TasksScreen(state = remember { TasksState(emptyList()) }, tasks = rows) }
        }
        compose.onNodeWithText("已完成").assertIsDisplayed()
        compose.onNodeWithText("1").assertDoesNotExist()
        assertEquals(2, compose.onAllNodesWithText("0").fetchSemanticsNodes().size)
    }

    /** Dawn 极简与暗夜珊瑚风格同样不展示已完成计数。 */
    @Test fun doneTabHidesCountInDawnStyle() = assertDoneTabHidesCount(cn.jkp.qingji.ui.packs.dawn.DAWN_CLASSIC_UI_PACK_ID)

    @Test fun doneTabHidesCountInSubsStyle() = assertDoneTabHidesCount(cn.jkp.qingji.ui.packs.subscriptions.SUBS_CLASSIC_UI_PACK_ID)

    private fun assertDoneTabHidesCount(packId: String) {
        val pack = AppUiPacks.resolve(packId)
        val rows = listOf(
            TaskSample(1L, "进行中的示例", "今天", ""),
            TaskSample(2L, "已完成的示例", "今天", "", done = true),
        )
        compose.setContent {
            QingjiTheme(darkTheme = false, spec = pack.themeSpec(false), overrides = pack.componentOverrides) {
                TasksScreen(state = remember { TasksState(emptyList()) }, tasks = rows)
            }
        }
        compose.onNodeWithText("已完成").assertIsDisplayed()
        // 进行中显示右上角计数角标 1；已完成同样有 1 项但不显示计数，0 项也不显示角标。
        assertEquals(1, compose.onAllNodesWithText("1").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("0").fetchSemanticsNodes().size)
        // 三个状态槽位平分轨道宽度，标签内容在各自槽位内居中。
        val doing = compose.onNodeWithText("进行中").getBoundsInRoot()
        val over = compose.onNodeWithText("已逾期").getBoundsInRoot()
        val done = compose.onNodeWithText("已完成").getBoundsInRoot()
        assertEquals(doing.width.value, over.width.value, 0.5f)
        assertEquals(over.width.value, done.width.value, 0.5f)
        val doneLabel = compose.onNodeWithText("已完成", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(((done.left + done.right) / 2).value, ((doneLabel.left + doneLabel.right) / 2).value, 1f)
        // 计数角标贴在标签右上角（水平间距约 2dp），不再挂在槽位右上角。
        val doingLabel = compose.onNodeWithText("进行中", useUnmergedTree = true).getBoundsInRoot()
        val badge = compose.onNodeWithText("1", useUnmergedTree = true).getBoundsInRoot()
        val gap = (badge.left - doingLabel.right).value
        assertTrue("角标应贴近标签右侧，实际间距 $gap", gap in 0f..5f)
        assertTrue("角标应位于标签上半部", badge.top.value < doingLabel.top.value)
    }

    /** 347dp 窄屏（真机宽度）下三个标签完整显示，不被裁切。 */
    @Test fun narrowPhoneTabsKeepCompleteLabelsInDawnStyle() =
        assertNarrowTabs(cn.jkp.qingji.ui.packs.dawn.DAWN_CLASSIC_UI_PACK_ID)

    @Test fun narrowPhoneTabsKeepCompleteLabelsInSubsStyle() =
        assertNarrowTabs(cn.jkp.qingji.ui.packs.subscriptions.SUBS_CLASSIC_UI_PACK_ID)

    private fun assertNarrowTabs(packId: String) {
        val pack = AppUiPacks.resolve(packId)
        val rows = listOf(
            TaskSample(1L, "进行中的示例", "今天", ""),
            TaskSample(2L, "已逾期的示例", "已逾期", "12/8 二"),
            TaskSample(3L, "已完成的示例", "今天", "", done = true),
        )
        compose.setContent {
            QingjiTheme(darkTheme = false, spec = pack.themeSpec(false), overrides = pack.componentOverrides) {
                Box(Modifier.width(347.dp)) {
                    TasksScreen(state = remember { TasksState(emptyList()) }, tasks = rows)
                }
            }
        }
        assertLabelsComplete(listOf("进行中", "已逾期", "已完成"))
    }

    /** 大字号下三标签降级为内容宽度并横向滚动，文字完整不裁切。 */
    @Test fun largeFontTabsScrollInsteadOfClipping() {
        val pack = AppUiPacks.resolve(cn.jkp.qingji.ui.packs.dawn.DAWN_CLASSIC_UI_PACK_ID)
        val rows = listOf(TaskSample(1L, "进行中的示例", "今天", ""))
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.3f)) {
                QingjiTheme(darkTheme = false, spec = pack.themeSpec(false), overrides = pack.componentOverrides) {
                    Box(Modifier.width(347.dp)) {
                        TasksScreen(state = remember { TasksState(emptyList()) }, tasks = rows)
                    }
                }
            }
        }
        val scrollable = compose.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).fetchSemanticsNodes()
        assertTrue(scrollable.isNotEmpty())
        assertLabelsComplete(listOf("进行中", "已逾期", "已完成"))
    }

    private fun assertLabelsComplete(labels: List<String>) {
        labels.forEach { label ->
            val node = compose.onNodeWithText(label, useUnmergedTree = true)
            node.assertIsDisplayed()
            val results = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { check(it(results)) }
            assertFalse("$label 被裁切", results.single().hasVisualOverflow)
        }
    }

    /** 近期全空但远期有待办：保留「今天 / 明天」纯展示占位，远期直接平级展开，且不显示冗余底部尾注。 */
    @Test fun nearTermEmptyShowsTodayTomorrowPlaceholdersAndAutoExpandsLater() {
        val rows = listOf(
            TaskSample(1L, "过期任务", "已逾期", "12/8 二"),
            TaskSample(2L, "预约体检", "更晚", "1/15"),
            TaskSample(3L, "买书架", "未安排", "未安排"),
        )
        compose.setContent { QingjiTheme { TasksScreen(state = remember { TasksState(emptyList()) }, tasks = rows) } }
        compose.onNodeWithText("近期暂无待办").assertDoesNotExist()
        compose.onNode(hasText("今天") and hasText("暂无安排")).assertIsDisplayed()
        compose.onNode(hasText("明天") and hasText("暂无安排")).assertIsDisplayed()
        compose.onNodeWithText("预约体检").assertIsDisplayed()
        compose.onNodeWithText("买书架").assertIsDisplayed()
        compose.onNodeWithText("更晚 1 · 未安排 1").assertDoesNotExist()
        compose.onNodeWithText("另有 1 项已逾期").assertDoesNotExist()
    }

    /** 今天有任务而明天为空时保留明天占位、未安排默认展开且可独立折叠；勾完最后一条近期待办后远期自动展开。 */
    @Test fun laterSectionsCollapseIndividuallyAndExpandWhenNearTermClears() {
        val initial = listOf(
            TaskSample(1L, "今天开会", "今天", "17:00"),
            TaskSample(2L, "预约体检", "更晚", "1/15"),
            TaskSample(3L, "买书架", "未安排", "未安排"),
            TaskSample(4L, "过期任务", "已逾期", "12/8 二"),
        )
        compose.setContent {
            var rows by remember { mutableStateOf(initial) }
            QingjiTheme {
                TasksScreen(
                    state = remember { TasksState(emptyList()) },
                    tasks = rows,
                    onUpdate = { updated -> rows = rows.map { if (it.id == updated.id) updated else it } },
                )
            }
        }
        compose.onNode(hasText("明天") and hasText("暂无安排")).assertIsDisplayed()
        compose.onNodeWithText("更晚 1 · 未安排 1").assertDoesNotExist()
        compose.onNodeWithText("预约体检").assertDoesNotExist()
        compose.onNodeWithText("买书架").assertIsDisplayed()
        compose.onNode(hasText("未安排") and hasClickAction()).performClick()
        compose.onNodeWithText("买书架").assertDoesNotExist()
        compose.onNodeWithText("更晚").performClick()
        compose.onNodeWithText("预约体检").assertIsDisplayed()
        compose.onNodeWithText("买书架").assertDoesNotExist()
        compose.onNodeWithText("更晚").performClick()
        compose.onNodeWithText("预约体检").assertDoesNotExist()
        compose.onNode(hasText("未安排") and hasClickAction()).performClick()
        compose.onNodeWithText("买书架").assertIsDisplayed()
        compose.onNodeWithContentDescription("完成：今天开会").performClick()
        compose.onNode(hasText("今天") and hasText("暂无安排")).assertIsDisplayed()
        compose.onNode(hasText("明天") and hasText("暂无安排")).assertIsDisplayed()
        compose.onNodeWithText("预约体检").assertIsDisplayed()
        compose.onNodeWithText("买书架").assertIsDisplayed()
    }

    /** 彻底空态隐藏日占位与底部尾注，并提供「查看 N 项已逾期」直达入口。 */
    @Test fun allClearHidesEndnoteAndLinksToOverdueTab() {
        val initial = listOf(
            TaskSample(1L, "今天开会", "今天", "17:00"),
            TaskSample(2L, "过期任务", "已逾期", "12/8 二"),
        )
        compose.setContent {
            var rows by remember { mutableStateOf(initial) }
            QingjiTheme {
                TasksScreen(
                    state = remember { TasksState(emptyList()) },
                    tasks = rows,
                    onUpdate = { updated -> rows = rows.map { if (it.id == updated.id) updated else it } },
                )
            }
        }
        compose.onNodeWithText("另有 1 项已逾期").assertDoesNotExist()
        compose.onNodeWithContentDescription("完成：今天开会").performClick()
        compose.onNodeWithText("全部处理完了").assertIsDisplayed()
        compose.onNodeWithText("多选").assertIsNotEnabled()
        compose.onNodeWithText("暂无安排").assertDoesNotExist()
        compose.onNodeWithText("查看 1 项已逾期").performClick()
        compose.onNodeWithText("过期任务").assertIsDisplayed()
        compose.onNodeWithText("多选").assertIsEnabled().performClick()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("已选择 1 项").assertExists()
        compose.onNodeWithText("过期任务").assertIsOn()
    }
}
