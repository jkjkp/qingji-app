package cn.jkp.qingji

import android.view.ViewTreeObserver
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso.pressBack
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun keyboardHidesNavigationAndDismissalRestoresIt() {
        compose.onNodeWithText("对话").performClick()
        // 发送按钮和输入框共用胶囊，观察开合过程，静止时的断言无法发现中途回弹。
        val send = compose.onNodeWithContentDescription("发送").fetchSemanticsNode()
        val docked = send.boundsInWindow.bottom
        val barTop = compose.onNodeWithTag("bottomNavigation").fetchSemanticsNode().boundsInWindow.top
        val positions = mutableListOf<Float>()
        val observer = ViewTreeObserver.OnPreDrawListener {
            positions.add(send.boundsInWindow.bottom)
            true
        }
        val decor = compose.activity.window.decorView
        compose.runOnUiThread { decor.viewTreeObserver.addOnPreDrawListener(observer) }
        try {
            compose.onNodeWithText("说一句话…").performClick()
            compose.waitUntil(5_000) { imeVisible() }
            val keyboardTop = compose.runOnIdle {
                val insets = requireNotNull(ViewCompat.getRootWindowInsets(decor))
                decor.height - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            }
            // 外接键盘可能只有候选栏，此时输入框无需上移。
            if (keyboardTop < barTop) compose.waitUntil(5_000) {
                compose.onNodeWithContentDescription("发送").fetchSemanticsNode().boundsInWindow.bottom < docked
            }
            compose.onNodeWithContentDescription("新对话").assertIsDisplayed()
            compose.onNodeWithContentDescription("发送").assertIsDisplayed()
            compose.onAllNodesWithText("待办").assertCountEquals(0)
            dismissKeyboard()
            compose.waitUntil(5_000) {
                compose.onNodeWithContentDescription("发送").fetchSemanticsNode().boundsInWindow.bottom == docked
            }
        } finally {
            compose.runOnUiThread { decor.viewTreeObserver.removeOnPreDrawListener(observer) }
        }
        val trace = "frames=$positions docked=$docked"
        android.util.Log.i("ChatImeDock", trace)
        assertTrue(trace, positions.isNotEmpty())
        assertTrue(trace, positions.all { it <= docked + 1f })
        compose.onNodeWithText("待办").assertIsDisplayed()
        compose.onNodeWithText("我的").assertIsDisplayed()
    }

    @Test fun newSessionDraftSurviveNavigationAndRecreation() {
        compose.onNodeWithText("对话").performClick()
        compose.onNodeWithContentDescription("新对话").performClick()
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        compose.onNodeWithText("说一句话…").performTextInput("保留这条草稿")
        compose.onNodeWithContentDescription("新对话").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送").assertIsDisplayed()
        compose.waitUntil(5_000) { imeVisible() }
        dismissKeyboard()
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("对话").performClick()
        compose.onNodeWithText("保留这条草稿").assertExists()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("保留这条草稿").assertExists()
        compose.onNodeWithContentDescription("选择对话").performClick()
        compose.onNodeWithText("对话历史").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("保留这条草稿").assertExists()
    }

    @Test fun imeStaysHiddenAfterReturningFromBackground() {
        compose.onNodeWithText("对话").performClick()
        compose.onNodeWithText("说一句话…").performClick()
        compose.waitUntil(5_000) { imeVisible() }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        assertFalse("回到应用时不应默认聚焦输入框弹出输入法", imeVisible())
    }

    private fun dismissKeyboard() {
        // 系统可先报告 IME 可见，下一帧对话才完成底栏切换并接管返回。
        // 等页面进入输入状态后再按系统返回，避免在切换过程中误退出根页面。
        val back = compose.activity.onBackPressedDispatcher
        compose.waitUntil("键盘展开且对话已接管返回", 5_000) {
            imeVisible() && compose.onAllNodesWithTag("bottomNavigation").fetchSemanticsNodes().isEmpty() &&
                compose.runOnIdle { back.hasEnabledCallbacks() }
        }
        pressBack()
        compose.waitUntil(5_000) {
            !imeVisible() && compose.onAllNodesWithText("我的").fetchSemanticsNodes().isNotEmpty()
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
