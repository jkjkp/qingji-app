package cn.jkp.qingji.ui.designsystem.primitives

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.QingjiRadius
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.sectionTitle
import cn.jkp.qingji.ui.theme.smallMetadata

data class NavBarItemData(
    val label: String,
    val icon: @Composable () -> Unit,
    val onClick: () -> Unit,
    val selected: Boolean,
)

data class StatusTabData(
    val key: String,
    val label: String,
    val count: Int,
    val alertDot: Boolean = false,
    val showCount: Boolean = true,
)

enum class EntryTileStyleTone { Peach, Lavender }

/**
 * 极少数结构差异较大的基础件可由风格包按需覆写渲染器，默认走 Classic / Token 驱动实现。
 */
interface UiComponentOverrides {
    @Composable
    fun CardContainer(
        modifier: Modifier,
        color: Color,
        content: @Composable () -> Unit,
    ) {
        val surface = QingjiDesign.surface
        val shapes = QingjiDesign.shapes
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(shapes.cardRadius),
            color = color.copy(alpha = color.alpha * surface.cardAlpha),
            border = BorderStroke(surface.cardBorderWidth, surface.cardBorderColor),
            shadowElevation = surface.cardElevation,
            content = content,
        )
    }

    @Composable
    fun CanvasBackdrop(
        modifier: Modifier,
        content: @Composable BoxScope.() -> Unit,
    ) {
        val brush = QingjiDesign.surface.canvasBrush
        val bgModifier = if (brush != null) {
            modifier.fillMaxSize().background(brush)
        } else {
            modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            Box(bgModifier, content = content)
        }
    }

    @Composable
    fun NavigationBar(
        items: List<NavBarItemData>,
        modifier: Modifier,
    ) {
        val colors = MaterialTheme.colorScheme
        val isDark = QingjiDesign.isDark
        CapsuleNavigationBar(
            items = items,
            modifier = modifier,
            trackColor = colors.surface,
            pillColor = colors.primary.copy(alpha = if (isDark) 0.10f else 0.08f),
            pillBorderColor = colors.primary.copy(alpha = if (isDark) 0.14f else 0.12f),
            borderColor = QingjiDesign.surface.cardBorderColor,
            selectedContentColor = colors.primary,
            unselectedContentColor = colors.onSurfaceVariant,
            shadowElevation = if (isDark) 2.dp else 4.dp,
        )
    }

    @Composable
    fun StatusTabStrip(
        tabs: List<StatusTabData>,
        activeKey: String,
        trailing: @Composable () -> Unit,
        onPick: (String) -> Unit,
        pageProgress: (() -> Float)? = null,
    ) {
        val underline = MaterialTheme.colorScheme.onSurface
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    tabs.forEach { tab ->
                        val active = tab.key == activeKey
                        DefaultStatusTabItem(
                            tab = tab, active = active,
                            countTint = if (active) underline else muted,
                            underline = underline, onPick = onPick,
                        )
                    }
                }
                trailing()
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
        }
    }

    @Composable
    fun EntryTile(
        title: String,
        lines: List<String>,
        onClick: () -> Unit,
        modifier: Modifier,
        icon: (@Composable (Color) -> Unit)?,
        tone: EntryTileStyleTone,
        chevron: @Composable () -> Unit,
    ) {
        val tones = QingjiDesign.colors.tileTones
        val pair = if (tone == EntryTileStyleTone.Peach) tones.peach else tones.lavender
        val surface = QingjiDesign.surface
        val shapes = QingjiDesign.shapes
        Surface(
            onClick = onClick, modifier = modifier, shape = RoundedCornerShape(shapes.groupCardRadius),
            color = MaterialTheme.colorScheme.surface.copy(alpha = surface.cardAlpha),
            border = BorderStroke(surface.cardBorderWidth, surface.cardBorderColor),
            shadowElevation = surface.cardElevation,
        ) {
            Box(Modifier.fillMaxSize().padding(QingjiSpacing.CardPadding)) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    if (icon != null) {
                        Box(
                            Modifier.size(36.dp).clip(RoundedCornerShape(QingjiRadius.Sm)).background(pair.container),
                            contentAlignment = Alignment.Center,
                        ) { icon(pair.content) }
                        Spacer(Modifier.height(QingjiSpacing.GapMd))
                    }
                    Text(title, style = MaterialTheme.typography.sectionTitle, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(QingjiSpacing.GapXs))
                    val slots = if (lines.size >= 2) lines else lines + List(2 - lines.size) { "" }
                    slots.forEach {
                        Text(
                            it.ifEmpty { " " }, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(Modifier.align(Alignment.BottomEnd)) { chevron() }
            }
        }
    }

    @Composable
    fun SectionCard(
        modifier: Modifier,
        content: @Composable () -> Unit,
    ) {
        Box(modifier) { content() }
    }
}

@Composable
private fun DefaultStatusTabItem(
    tab: StatusTabData,
    active: Boolean,
    countTint: Color,
    underline: Color,
    onPick: (String) -> Unit,
) {
    val target = remember { BringIntoViewRequester() }
    LaunchedEffect(active) { if (active) target.bringIntoView() }
    val countStyle = MaterialTheme.typography.smallMetadata
    val labelTint = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .bringIntoViewRequester(target)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .clickable(onClickLabel = "切换到${tab.label}") { onPick(tab.key) }
            .then(
                if (!active) Modifier else Modifier.drawBehind {
                    val y = size.height - 1.25.dp.toPx()
                    drawLine(underline, Offset(0f, y), Offset(size.width, y), 2.5.dp.toPx())
                },
            )
            .padding(top = 12.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            tab.label, style = MaterialTheme.typography.titleMedium, color = labelTint,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        )
        if (tab.showCount) Box(Modifier.padding(start = 4.dp).graphicsLayer { translationY = -4.dp.toPx() }) {
            Text("000", Modifier.alpha(0f).clearAndSetSemantics {}, style = countStyle, color = countTint, maxLines = 1, softWrap = false)
            Text(tab.count.toString(), style = countStyle, color = countTint, maxLines = 1, softWrap = false)
        }
    }
}

object DefaultUiComponentOverrides : UiComponentOverrides

@Composable
fun QingjiCanvas(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    QingjiDesign.components.CanvasBackdrop(modifier, content)
}
