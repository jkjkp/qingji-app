package cn.jkp.qingji.ui.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos

/** 等待反馈独占一行，正文由消息列表展示。只在绘制时读取动画，避免每帧重组列表。 */
@Composable
internal fun ReplyWaitingDots() {
    val lineHeight = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val elapsed = rememberInfiniteTransition(label = "等待回复").animateFloat(
        initialValue = 0f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
        label = "三点渐亮",
    )
    Canvas(Modifier.size(23.dp, lineHeight).semantics {
        contentDescription = "正在回复"
        liveRegion = LiveRegionMode.Polite
    }) {
        val radius = 2.5.dp.toPx()
        val step = 9.dp.toPx()
        val time = elapsed.value
        repeat(3) { index ->
            // 首尾均回到同一亮度，系统关闭动画时保留三个静态圆点。
            val phase = ((time - index * 160f) / 768f).coerceIn(0f, 1f)
            val alpha = 0.71f - 0.29f * cos(2 * PI * phase).toFloat()
            drawCircle(color, radius, Offset(radius + index * step, center.y), alpha)
        }
    }
}
