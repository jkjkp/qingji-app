package cn.jkp.qingji

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertTrue
import org.junit.Rule

abstract class KeyboardTouchFixture {
    @get:Rule val compose = createComposeRule()

    protected fun text(value: String) = compose.onNodeWithText(value)
    protected fun action(value: String) = compose.onNodeWithContentDescription(value)

    protected fun show(content: @Composable () -> Unit) {
        compose.setContent {
            QingjiTheme { Box(Modifier.fillMaxSize().safeDrawingPadding()) { content() } }
        }
    }

    protected fun SemanticsNodeInteraction.point(x: Float = .5f, y: Float = .5f): Offset {
        val node = assertIsDisplayed().fetchSemanticsNode()
        return node.positionOnScreen + Offset(node.size.width * x, node.size.height * y)
    }

    // performClick/performTouchInput 可以绕过窗口分发。向系统注入触摸，覆盖遮罩及按钮的真实命中。
    protected fun touch(start: Offset, end: Offset = start) {
        val driver = InstrumentationRegistry.getInstrumentation().uiAutomation
        val down = SystemClock.uptimeMillis()
        fun event(action: Int, p: Offset) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, p.x, p.y, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(driver.injectInputEvent(e, true)) } finally { e.recycle() }
        }
        event(MotionEvent.ACTION_DOWN, start)
        if (start != end) for (i in 1..10) {
            SystemClock.sleep(16)
            event(MotionEvent.ACTION_MOVE, start + (end - start) * (i / 10f))
        }
        event(MotionEvent.ACTION_UP, end)
        compose.waitForIdle()
    }

    protected fun SemanticsNodeInteraction.ime(visible: Boolean, checkFocus: Boolean = true) {
        val view = (fetchSemanticsNode().root as ViewRootForTest).view
        if (visible) assertIsFocused()
        assertTrue("测试窗口需要持有焦点", compose.runOnIdle { view.hasWindowFocus() })
        compose.waitUntil(10000) {
            compose.runOnIdle {
                ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == visible
            }
        }
        compose.waitForIdle()
        if (checkFocus) { if (visible) assertIsFocused() else assertIsNotFocused() }
    }
}
