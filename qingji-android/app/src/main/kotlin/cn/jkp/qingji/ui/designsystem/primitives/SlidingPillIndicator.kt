package cn.jkp.qingji.ui.designsystem.primitives

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import cn.jkp.qingji.ui.theme.smallMetadata
import kotlin.math.floor

/** 状态标签文字宽度不足时从 15sp 逐级缩到 11sp，不裁切；仍放不下时由系统省略。 */
internal val StatusTabLabelAutoSize: TextAutoSize = TextAutoSize.StepBased(
    minFontSize = 11.sp,
    maxFontSize = 15.sp,
    stepSize = 0.5.sp,
)

/**
 * 状态标签与其计数角标：角标贴在文字右上角（右移 2dp、上移 5dp），
 * 不参与宽度测量，标签文字仍居中于槽位；[badge] 为空时只显示标签。
 */
@Composable
internal fun StatusTabLabel(
    label: String,
    color: Color,
    badge: String?,
    badgeColor: Color,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        content = {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = color,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                autoSize = StatusTabLabelAutoSize,
            )
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.smallMetadata,
                    color = badgeColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        },
    ) { measurables, constraints ->
        val labelPlaceable = measurables.first().measure(constraints)
        val badgePlaceable = measurables.getOrNull(1)?.measure(Constraints())
        val gap = 2.dp.roundToPx()
        val lift = 5.dp.roundToPx()
        layout(labelPlaceable.width, labelPlaceable.height) {
            labelPlaceable.place(0, 0)
            badgePlaceable?.place(labelPlaceable.width + gap, -lift)
        }
    }
}

/** 单个标签槽位的水平几何信息（相对轨道父容器）。 */
internal data class TabSlotBounds(
    val left: Float,
    val width: Float,
) {
    companion object {
        val Empty = TabSlotBounds(0f, 0f)
    }
}

/** 根据连续进度 [progress] 在相邻标签槽位之间线性插值，供单一滑动胶囊绘制使用。 */
internal fun interpolateTabSlot(slots: List<TabSlotBounds>, progress: Float): TabSlotBounds {
    if (slots.isEmpty()) return TabSlotBounds.Empty
    val clamped = progress.coerceIn(0f, (slots.size - 1).toFloat())
    val i0 = floor(clamped).toInt().coerceIn(0, slots.lastIndex)
    val i1 = (i0 + 1).coerceIn(0, slots.lastIndex)
    val a = slots[i0]
    val b = slots[i1]
    if (a.width <= 0f || b.width <= 0f) return if (a.width > 0f) a else b
    val fraction = clamped - i0
    return TabSlotBounds(
        left = lerp(a.left, b.left, fraction),
        width = lerp(a.width, b.width, fraction),
    )
}

/**
 * 等宽标签的单一滑动胶囊轨道（用于底部导航栏）：
 * 仅在 draw 阶段读取弹簧进度绘制唯一一块滑块，切换过程零重组、零阴影闪烁。
 */
@Composable
fun EqualWidthSlidingPillRow(
    itemCount: Int,
    selectedIndex: Int,
    pillColor: Color,
    pillRadius: Dp,
    modifier: Modifier = Modifier,
    pillBorderColor: Color = Color.Transparent,
    pillBorderWidth: Dp = 1.dp,
    spacing: Dp = 4.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val safeIndex = selectedIndex.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
    val animatedIndex by animateFloatAsState(
        targetValue = safeIndex.toFloat(),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 680f,
        ),
        label = "equalSlidingPill",
    )
    Row(
        modifier = modifier.drawBehind {
            if (itemCount <= 0 || size.width <= 0f || size.height <= 0f) return@drawBehind
            val gapPx = spacing.toPx()
            val itemWidth = (size.width - gapPx * (itemCount - 1)) / itemCount
            if (itemWidth <= 0f) return@drawBehind
            val progress = animatedIndex.coerceIn(0f, (itemCount - 1).toFloat())
            val left = progress * (itemWidth + gapPx)
            val radiusPx = pillRadius.toPx()
            val corner = CornerRadius(radiusPx, radiusPx)
            drawRoundRect(
                color = pillColor,
                topLeft = Offset(left, 0f),
                size = Size(itemWidth, size.height),
                cornerRadius = corner,
            )
            if (pillBorderColor.alpha > 0f && pillBorderWidth > 0.dp) {
                val strokePx = pillBorderWidth.toPx()
                val half = strokePx / 2f
                drawRoundRect(
                    color = pillBorderColor,
                    topLeft = Offset(left + half, half),
                    size = Size((itemWidth - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius((radiusPx - half).coerceAtLeast(0f)),
                    style = Stroke(width = strokePx),
                )
            }
        },
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * 等宽标签的单一滑动胶囊轨道（用于顶部三状态标签）：
 * 默认各槽位平分轨道宽度，传入 [continuousProgress] 时与 HorizontalPager 1:1 实时跟手移动；
 * 未传入时自动使用无过冲弹簧平滑过渡。大字号等窄屏场景可设 [equalWidth] 为 false，
 * 由内容决定槽位宽度，配合调用方横向滚动避免文字被裁切。
 */
@Composable
fun MeasuredSlidingPillRow(
    itemCount: Int,
    selectedIndex: Int,
    pillColor: Color,
    pillRadius: Dp,
    modifier: Modifier = Modifier,
    pillBorderColor: Color = Color.Transparent,
    pillBorderWidth: Dp = 1.dp,
    spacing: Dp = 4.dp,
    continuousProgress: (() -> Float)? = null,
    equalWidth: Boolean = true,
    itemContent: @Composable RowScope.(index: Int, slotModifier: Modifier) -> Unit,
) {
    val safeIndex = selectedIndex.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
    val slots = remember(itemCount) { MutableList(itemCount.coerceAtLeast(0)) { TabSlotBounds.Empty } }
    var layoutTick by remember(itemCount) { mutableIntStateOf(0) }
    val fallbackIndex by animateFloatAsState(
        targetValue = safeIndex.toFloat(),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 680f,
        ),
        label = "measuredSlidingPill",
    )
    Row(
        modifier = modifier.drawBehind {
            @Suppress("UNUSED_EXPRESSION")
            layoutTick // 仅在槽位首次测量或字号变更时触发重绘
            if (slots.isEmpty() || size.height <= 0f) return@drawBehind
            val progress = continuousProgress?.invoke() ?: fallbackIndex
            val rect = interpolateTabSlot(slots, progress)
            if (rect.width <= 0f) return@drawBehind
            val radiusPx = pillRadius.toPx()
            val corner = CornerRadius(radiusPx, radiusPx)
            drawRoundRect(
                color = pillColor,
                topLeft = Offset(rect.left, 0f),
                size = Size(rect.width, size.height),
                cornerRadius = corner,
            )
            if (pillBorderColor.alpha > 0f && pillBorderWidth > 0.dp) {
                val strokePx = pillBorderWidth.toPx()
                val half = strokePx / 2f
                drawRoundRect(
                    color = pillBorderColor,
                    topLeft = Offset(rect.left + half, half),
                    size = Size((rect.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius((radiusPx - half).coerceAtLeast(0f)),
                    style = Stroke(width = strokePx),
                )
            }
        },
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (index in 0 until itemCount) {
            val placed = Modifier.onPlaced { coords ->
                val next = TabSlotBounds(coords.positionInParent().x, coords.size.width.toFloat())
                if (slots[index] != next) {
                    slots[index] = next
                    layoutTick++
                }
            }
            itemContent(index, if (equalWidth) Modifier.weight(1f).then(placed) else placed)
        }
    }
}
