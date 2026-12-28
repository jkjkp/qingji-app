package cn.jkp.qingji.ui.mine

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import java.time.LocalDate

internal data class HeatPreview(val day: LocalDate, val touch: IntOffset, val showRight: Boolean)

internal fun showOnRight(fraction: Float, previous: Boolean?): Boolean = when {
    fraction < .4f -> true
    fraction > .6f -> false
    else -> previous ?: (fraction < .5f)
}

internal suspend fun PointerInputScope.heatmapGestures(
    coordinates: () -> LayoutCoordinates?,
    dayAt: (Offset) -> LocalDate?,
    haptics: HapticFeedback,
    onTap: (LocalDate) -> Unit,
    onPreview: (HeatPreview?) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown()
    if (dayAt(down.position) == null) return@awaitEachGesture
    // 长按前允许横向滚动和外层列表拦截，取消与超时必须区分。
    val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        waitForUpOrCancellation()?.let { up ->
            up.consume()
            dayAt(up.position)?.let(onTap)
        }
        true
    }
    if (ended == true) return@awaitEachGesture

    var side: Boolean? = null
    try {
        var event = currentEvent
        while (true) {
            val change = event.changes.singleOrNull() ?: break
            if (change.id != down.id || change.isConsumed) break
            change.consume()
            if (!change.pressed) break
            val canvas = coordinates()?.takeIf { it.isAttached } ?: break
            val visible = canvas.boundsInWindow()
            val touch = canvas.localToWindow(change.position)
            val day = dayAt(change.position)
            if (day == null || !visible.contains(touch)) {
                onPreview(null)
            } else {
                if (side == null) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                side = showOnRight((touch.x - visible.left) / visible.width, side)
                onPreview(HeatPreview(day, touch.round(), side))
            }
            event = awaitPointerEvent()
        }
    } finally {
        onPreview(null)
    }
}
