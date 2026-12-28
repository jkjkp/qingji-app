package cn.jkp.qingji.ui.headless

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import cn.jkp.qingji.R

/** 无样式交互层：软键盘展开时的点击意图策略，不绑定任何视觉风格。 */
enum class KeyboardTapPolicy { DismissOnly, DismissAndExecute, KeepAndExecute }

/** 在按下时只决定是否放行。业务动作始终由原控件响应，不向收键盘后的布局补发点击。 */
@Composable
fun Modifier.keyboardTapPolicy(action: KeyboardTapPolicy = KeyboardTapPolicy.DismissAndExecute): Modifier {
    val view = LocalView.current
    val target = remember(view, action) { TapTarget(action) }
    DisposableEffect(view, target) {
        val targets = view.targets()
        targets.add(target)
        onDispose { targets.remove(target) }
    }
    return onGloballyPositioned { target.coordinates = it }
}

/** 只在编辑期间接管当前窗口。弹窗、底部面板的遮罩也在该窗口内，不能只监听页面空白。 */
@Composable
fun Modifier.dismissKeyboardOutsidePolicy(
    onOutsideTap: (() -> Unit)? = null,
    protectOutside: Boolean = false,
    editableHeight: (() -> Float)? = null,
): Modifier {
    val view = LocalView.current
    val dialog = view.parent as? DialogWindowProvider
    val window = dialog?.window ?: LocalActivity.current?.window
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    val field = remember { FieldPosition() }
    val height by rememberUpdatedState(editableHeight)
    val outsideAction by rememberUpdatedState(onOutsideTap)
    val protect by rememberUpdatedState(protectOutside || dialog != null)
    if (focused && window != null) {
        DisposableEffect(window, view, focus, keyboard) {
            val previous = window.callback
            val handler = OutsideTapCallback(
                previous, ViewConfiguration.get(view.context).scaledTouchSlop,
                policy = { event ->
                    val ime = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime())
                    when {
                        !focused || ime != true || !field.outside(event, height) -> KeyboardTapPolicy.KeepAndExecute
                        outsideAction != null || !field.outside(event, null) -> KeyboardTapPolicy.DismissOnly
                        else -> view.keyboardTapPolicyAt(
                            event,
                            if (protect) KeyboardTapPolicy.DismissOnly else KeyboardTapPolicy.DismissAndExecute,
                        )
                    }
                },
                dismiss = {
                    if (focused) {
                        val action = outsideAction
                        if (action != null) action() else {
                            focus.clearFocus()
                            keyboard?.hide()
                        }
                    }
                },
            )
            window.callback = handler
            onDispose {
                handler.release()
                if (window.callback === handler) window.callback = previous
            }
        }
    }
    return keyboardTapPolicy(KeyboardTapPolicy.KeepAndExecute)
        .onGloballyPositioned { field.coordinates = it }
        .onFocusChanged { focused = it.isFocused }
}

private class TapTarget(val action: KeyboardTapPolicy) {
    var coordinates: LayoutCoordinates? = null
}

private class TapTargets : ArrayList<TapTarget>()

private fun View.targets(): TapTargets =
    getTag(R.id.keyboard_tap_targets) as? TapTargets
        ?: TapTargets().also { setTag(R.id.keyboard_tap_targets, it) }

private fun View.keyboardTapPolicyAt(event: MotionEvent, fallback: KeyboardTapPolicy): KeyboardTapPolicy {
    val point = Offset(event.x, event.y)
    var result = fallback
    var area = Float.POSITIVE_INFINITY
    for (target in targets()) {
        val coords = target.coordinates?.takeIf { it.isAttached } ?: continue
        val bounds = coords.boundsInWindow()
        if (point in bounds && bounds.width * bounds.height < area) {
            area = bounds.width * bounds.height
            result = target.action
        }
    }
    return result
}

private class FieldPosition {
    var coordinates: LayoutCoordinates? = null

    fun outside(event: MotionEvent, height: (() -> Float)?): Boolean {
        val bounds = coordinates?.takeIf { it.isAttached }?.boundsInWindow() ?: return false
        val bottom = height?.let { minOf(bounds.bottom, bounds.top + it()) } ?: bounds.bottom
        return event.x < bounds.left || event.x >= bounds.right || event.y < bounds.top || event.y >= bottom
    }
}

private class OutsideTapCallback(
    private val delegate: Window.Callback,
    private val slop: Int,
    private val policy: (MotionEvent) -> KeyboardTapPolicy,
    private val dismiss: () -> Unit,
) : Window.Callback by delegate {
    private var pending: MotionEvent? = null
    private var blocked = false

    fun release() {
        pending?.recycle()
        pending = null
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            release()
            val action = policy(event)
            if (action == KeyboardTapPolicy.KeepAndExecute) return delegate.dispatchTouchEvent(event)
            blocked = action == KeyboardTapPolicy.DismissOnly
            pending = MotionEvent.obtain(event)
            return blocked || delegate.dispatchTouchEvent(event)
        }
        val start = pending ?: return delegate.dispatchTouchEvent(event)
        val dx = event.x - start.x
        val dy = event.y - start.y
        val moved = event.pointerCount > 1 || dx * dx + dy * dy > slop * slop
        when {
            event.actionMasked == MotionEvent.ACTION_CANCEL -> release()
            moved && event.actionMasked != MotionEvent.ACTION_UP -> {
                pending = null
                try {
                    if (blocked) delegate.dispatchTouchEvent(start)
                } finally {
                    start.recycle()
                }
                return delegate.dispatchTouchEvent(event)
            }
            event.actionMasked == MotionEvent.ACTION_UP -> {
                release()
                if (!blocked) delegate.dispatchTouchEvent(event)
                if (!moved) dismiss()
                return true
            }
        }
        return blocked || delegate.dispatchTouchEvent(event)
    }
}
