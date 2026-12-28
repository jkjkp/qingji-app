package cn.jkp.qingji.ui.headless

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** 无样式反馈超时控制：遵循系统无障碍推荐停留时长，任何风格反馈条共用。 */
@Composable
fun AutoDismissFeedback(
    key: Any?,
    durationMillis: Long,
    hasIcons: Boolean,
    hasControls: Boolean,
    onDismiss: () -> Unit,
) {
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(key, accessibility) {
        if (key == null) return@LaunchedEffect
        val timeout = accessibility?.calculateRecommendedTimeoutMillis(
            durationMillis,
            containsIcons = hasIcons,
            containsText = true,
            containsControls = hasControls,
        ) ?: durationMillis
        delay(timeout)
        onDismiss()
    }
}

/** 向下轻滑关闭反馈条的无样式手势修饰符。 */
fun Modifier.swipeDownToDismiss(
    key: Any?,
    threshold: Dp = 24.dp,
    onDismiss: () -> Unit,
): Modifier = pointerInput(key) {
    var distance = 0f
    detectVerticalDragGestures(
        onDragStart = { distance = 0f },
        onVerticalDrag = { _, delta -> distance += delta },
        onDragEnd = { if (distance >= threshold.toPx()) onDismiss() },
    )
}
