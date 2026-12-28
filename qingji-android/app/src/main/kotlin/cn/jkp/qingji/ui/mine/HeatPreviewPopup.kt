package cn.jkp.qingji.ui.mine

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFormat = DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)
internal fun heatDate(day: LocalDate): String = day.format(dateFormat)
internal fun activityCountText(count: Int?) = if (count == null || count == 0) "无活动" else "$count 次活动"

internal data class HeatPopupPosition(
    val touch: IntOffset,
    val showRight: Boolean,
    val margins: IntRect,
    val gap: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - margins.right - popupContentSize.width).coerceAtLeast(margins.left)
        val maxY = (windowSize.height - margins.bottom - popupContentSize.height).coerceAtLeast(margins.top)
        val right = touch.x + gap
        val left = touch.x - gap - popupContentSize.width
        val x = when {
            right > maxX && left >= margins.left -> left
            left < margins.left && right <= maxX -> right
            showRight -> right
            else -> left
        }.coerceIn(margins.left, maxX)
        val above = touch.y - gap * 2 - popupContentSize.height
        // 顶部空间有限时先沿对侧上移，只有横向也无法避开手指时才翻到下方。
        val overlaps = x < right && x > left
        val y = if (above < margins.top && overlaps) touch.y + gap * 2 else above
        return IntOffset(x, y.coerceIn(margins.top, maxY))
    }
}

@Composable
internal fun HeatPreviewPopup(preview: HeatPreview?, counts: Map<LocalDate, Int>) {
    var last by remember { mutableStateOf<HeatPreview?>(null) }
    if (preview != null) SideEffect { last = preview }
    val opacity = animateFloatAsState(if (preview == null) 0f else 1f, tween(100), label = "活动预览")
    val item = preview ?: last?.takeIf { opacity.value > 0f } ?: return
    val safe = WindowInsets.safeDrawing
    val direction = LocalLayoutDirection.current
    val position = with(LocalDensity.current) {
        val pad = 8.dp.roundToPx()
        val margins = IntRect(
            safe.getLeft(this, direction) + pad, safe.getTop(this) + pad,
            safe.getRight(this, direction) + pad, safe.getBottom(this) + pad,
        )
        HeatPopupPosition(item.touch, item.showRight, margins, 24.dp.roundToPx())
    }
    val popupBg = QingjiDesign.colors.heatPopupBg
    val popupContent = QingjiDesign.colors.heatPopupContent
    Popup(popupPositionProvider = position) {
        Column(
            Modifier.graphicsLayer { alpha = opacity.value }
                .background(popupBg, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(heatDate(item.day), color = popupContent.copy(alpha = .82f), fontSize = 12.sp, lineHeight = 17.sp)
            Text(activityCountText(counts[item.day]), color = popupContent, fontSize = 14.sp,
                lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
