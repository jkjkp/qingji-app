package cn.jkp.qingji

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso.pressBack
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class IdeaKeyboardTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun action(description: String) = compose.onNodeWithContentDescription(description)
    private fun save() = compose.onNodeWithText("保存").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
    private fun keyboardTop(): Int? = compose.runOnIdle {
        val view = compose.activity.window.decorView
        val insets = requireNotNull(ViewCompat.getRootWindowInsets(view))
        val ime = WindowInsetsCompat.Type.ime()
        if (insets.isVisible(ime)) view.height - insets.getInsets(ime).bottom else null
    }

    @Test fun longDraftAndTagSheetKeepInputAndActionsAboveKeyboard() {
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithTag("mineOverview").performScrollToNode(hasText("想法"))
        compose.onNodeWithText("想法").performClick()
        action("新增想法").performClick()
        compose.waitUntil(8000) { keyboardTop() != null }
        val body = action("想法内容")
        val draft = "散步时，听见远处传来的钟声。\n".repeat(60) + "最后一行"
        body.performTextInput(draft)
        compose.waitUntil(5000) { save().bottom <= (keyboardTop() ?: 0) }
        val raised = save()
        assertTrue(body.fetchSemanticsNode().boundsInWindow.bottom <= raised.top)
        val selection = body.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertEquals(draft.length, selection.end)
        pressBack()
        compose.waitUntil(5000) { keyboardTop() == null && save().bottom > raised.bottom }
        val docked = save()
        body.performClick()
        compose.waitUntil(5000) { keyboardTop() != null && save() == raised }
        val cursor = body.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        action("编辑标签").performClick()
        val search = action("搜索或新建标签")
        search.assertIsDisplayed().assertIsNotFocused().performClick()
        search.performTextInput("测试临时标签")
        compose.onNodeWithText("新建并选用「测试临时标签」").assertIsDisplayed().performClick()
        compose.onNodeWithText("完成").assertIsDisplayed().performClick()
        compose.waitUntil(5000) { keyboardTop() == null && save() == docked }
        body.assertTextEquals(draft)
        assertEquals(cursor, body.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        android.util.Log.i("IdeaIme", "raised=$raised docked=$docked")
        pressBack()
        compose.onNodeWithText("放弃修改").performClick()
        action("新增想法").assertExists()
    }
}
