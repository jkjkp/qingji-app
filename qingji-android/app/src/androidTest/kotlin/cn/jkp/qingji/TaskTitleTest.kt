package cn.jkp.qingji

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.jkp.qingji.ui.tasks.TaskSample
import cn.jkp.qingji.ui.tasks.TasksScreen
import cn.jkp.qingji.ui.tasks.TasksState
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 待办行手势：单击直接进入编辑页，无双击语义。 */
@RunWith(AndroidJUnit4::class)
class TaskTitleTest {
    @get:Rule val compose = createComposeRule()
    private val field get() = compose.onNodeWithContentDescription("编辑待办标题")
    private val longTitle = "整理本周进度📚和项目记录 https://example.com/".repeat(36) + "末尾"
    private var saved: String? = null
    private var edited: Long? = null
    @Volatile private var info: EditorInfo? = null

    private fun show(title: String, overdue: Boolean = false) {
        val row = TaskSample(1, title, if (overdue) "已逾期" else "今天", "16:30", note = "备注在最后")
        val recorder = PlatformTextInputInterceptor { request, next ->
            next.startInputMethod { attributes ->
                request.createInputConnection(attributes).also { info = attributes }
            }
        }
        compose.setContent {
            InterceptPlatformTextInput(recorder) {
                QingjiTheme {
                    TasksScreen(
                        remember { TasksState(listOf(row)) },
                        Modifier.width(320.dp),
                        onRename = { _, title -> saved = title; true },
                        onEditPage = { edited = it.id },
                        onPostponeOne = { _, _, _, _ -> null },
                    )
                }
            }
        }
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { check(it(results)) }
        return results.single()
    }

    @Test fun singleTapOpensEditPageWithoutKeyboard() {
        show(longTitle, overdue = true)
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithText(longTitle).performClick()
        compose.waitUntil(5000) { edited == 1L }
        compose.runOnIdle {
            assertEquals(1L, edited)
            assertNull(info)
            assertNull(saved)
        }
        field.assertDoesNotExist()
        compose.onNode(isPopup()).assertDoesNotExist()
    }

    @Test fun accessibilityClickOpensEditPage() {
        show("整理计划")
        val node = compose.onNodeWithText("整理计划").fetchSemanticsNode()
        compose.runOnIdle {
            assertTrue(node.config.getOrNull(SemanticsActions.CustomActions).isNullOrEmpty())
        }
        compose.onNodeWithText("整理计划").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5000) { edited == 1L }
        compose.runOnIdle {
            assertEquals(1L, edited)
            assertNull(info)
        }
        field.assertDoesNotExist()
    }

    @Test fun overflowOpensScrollableReadOnlyDetailWithEditAction() {
        show(longTitle)
        val layout = compose.onNodeWithText(longTitle, useUnmergedTree = true).layout()
        assertEquals(3, layout.lineCount)
        assertTrue(layout.isLineEllipsized(2))
        compose.onNodeWithText("全文").performClick()
        compose.onNodeWithText("待办详情").assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithText("备注在最后").assertIsNotDisplayed().performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("编辑").performClick()
        compose.runOnIdle { assertEquals(1L, edited); assertNull(saved) }
    }

    @Test fun overdueTitleKeepsPostponeAndOpensEditOnSingleTap() {
        val title = "第一行\n第二行\n第三行"
        show(title, overdue = true)
        compose.onNodeWithText("已逾期").performClick()
        compose.onNodeWithText("全文").assertDoesNotExist()
        val button = compose.onNodeWithContentDescription("推迟：$title")
        button.assertIsDisplayed()
        compose.onNodeWithText("16:30").assertIsDisplayed()
        compose.onNodeWithText(title).performClick()
        compose.waitUntil(5000) { edited == 1L }
        button.assertIsDisplayed()
        compose.onNodeWithText("16:30").assertIsDisplayed()
    }
}
