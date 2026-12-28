package cn.jkp.qingji.ui.packs.dawn

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.designsystem.primitives.EntryTileStyleTone
import cn.jkp.qingji.ui.designsystem.primitives.StatusTabData
import cn.jkp.qingji.ui.designsystem.primitives.StatusTabLabel
import cn.jkp.qingji.ui.theme.QingjiSpacing

@Composable
internal fun DawnGradientEntryTile(
    title: String,
    lines: List<String>,
    onClick: () -> Unit,
    modifier: Modifier,
    icon: (@Composable (Color) -> Unit)?,
    tone: EntryTileStyleTone,
    chevron: @Composable () -> Unit,
) {
    val isDark = QingjiDesign.isDark
    val gradient = when (tone) {
        EntryTileStyleTone.Peach -> if (isDark) DawnPalette.KpiOrangeDark else DawnPalette.KpiOrangeLight
        EntryTileStyleTone.Lavender -> if (isDark) DawnPalette.KpiGreenDark else DawnPalette.KpiGreenLight
    }
    val shape = RoundedCornerShape(QingjiDesign.shapes.groupCardRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(gradient))
            .clickable(onClick = onClick)
            .padding(QingjiSpacing.CardPadding),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.24f)),
                        contentAlignment = Alignment.Center,
                    ) { icon(Color.White) }
                }
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalContentColor provides Color.White) { chevron() }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val slots = if (lines.size >= 2) lines else lines + List(2 - lines.size) { "" }
                slots.forEach { line ->
                    Text(
                        text = line.ifEmpty { " " },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.90f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            DawnMiniTicks(Modifier.fillMaxWidth().height(10.dp))
        }
    }
}

@Composable
internal fun DawnStatusTabPill(
    tab: StatusTabData,
    active: Boolean,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = remember { BringIntoViewRequester() }
    LaunchedEffect(active) { if (active) target.bringIntoView() }
    val colors = MaterialTheme.colorScheme
    val labelColor by animateColorAsState(
        targetValue = if (active) colors.onSurface else colors.onSurfaceVariant,
        animationSpec = tween(durationMillis = 150),
        label = "dawnTabTint",
    )
    val interaction = remember(tab.key) { MutableInteractionSource() }
    // 计数角标贴在标签文字右上角，不占文字宽度；已逾期用错误色数字角标替代左侧红点。
    val badge = tab.count.takeIf { it > 0 && (tab.showCount || tab.alertDot) }
    Box(
        modifier = modifier
            .bringIntoViewRequester(target)
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClickLabel = "切换到${tab.label}",
            ) { onPick(tab.key) },
        contentAlignment = Alignment.Center,
    ) {
        StatusTabLabel(
            label = tab.label,
            color = labelColor,
            badge = badge?.let { if (it > 99) "99+" else it.toString() },
            badgeColor = if (tab.alertDot) QingjiDesign.colors.notifyDot else labelColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun DawnMiniTicks(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val count = 20
        val step = size.width / count
        val width = (step * 0.36f).coerceAtLeast(1.5f)
        for (i in 0 until count) {
            val h = size.height * (0.30f + ((i * 5 + 2) % 6) * 0.12f)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.42f),
                topLeft = Offset(i * step, size.height - h),
                size = Size(width, h),
                cornerRadius = CornerRadius(width / 2f),
            )
        }
    }
}
