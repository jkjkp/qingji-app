package cn.jkp.qingji

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 待办列表手势：单击进入编辑页并保留滚动位置，无双击语义。 */
@RunWith(AndroidJUnit4::class)
class TasksInlineKeyboardTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun singleTapOpensEditPageAndBackRestoresCompletedList() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tasks = (context as QingjiApplication).container.tasks
        val ids = mutableListOf<Long>()
        try {
            runBlocking {
                repeat(22) { index ->
                    val id = tasks.create("单击查看第${index}项", "第${index}项备注")
                    ids.add(id)
                    tasks.setCompleted(id, true)
                }
            }
            compose.onNodeWithText("已完成").performClick()
            val list = compose.onNodeWithTag("todoList")
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("单击查看第", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            list.performScrollToIndex(16)
            val scroll = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            assertTrue(scroll > 0f)
            val row = compose.onAllNodesWithText("单击查看第", substring = true)[1]
            val title = row.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            row.performTouchInput { click() }
            compose.waitUntil(5000) {
                compose.onAllNodesWithText("编辑待办").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("编辑待办").assertIsDisplayed()
            compose.onNodeWithText("标题").assertIsNotFocused()
            compose.onNodeWithText(title.removePrefix("单击查看") + "备注").assertIsDisplayed()
            compose.onNodeWithContentDescription("编辑待办标题").assertDoesNotExist()
            assertTrue(!imeVisible())
            androidx.test.espresso.Espresso.pressBack()
            compose.waitUntil(5000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(title).assertIsDisplayed()
            val restored = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            org.junit.Assert.assertEquals(scroll, restored, .001f)
        } finally {
            runBlocking { ids.forEach { tasks.delete(it) } }
        }
    }

    private fun imeVisible(): Boolean {
        var visible = false
        compose.activityRule.scenario.onActivity { activity ->
            visible = ViewCompat.getRootWindowInsets(activity.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return visible
    }
}
