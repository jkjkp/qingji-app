package cn.jkp.qingji.ui.packs.subscriptions

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.designsystem.primitives.CapsuleNavigationBar
import cn.jkp.qingji.ui.designsystem.primitives.EntryTileStyleTone
import cn.jkp.qingji.ui.designsystem.primitives.MeasuredSlidingPillRow
import cn.jkp.qingji.ui.designsystem.primitives.NavBarItemData
import cn.jkp.qingji.ui.designsystem.primitives.StatusTabData
import cn.jkp.qingji.ui.designsystem.primitives.StatusTabLabel
import cn.jkp.qingji.ui.designsystem.primitives.UiComponentOverrides
import cn.jkp.qingji.ui.theme.QingjiSpacing

/**
 * `#subscriptions`（暗夜珊瑚）4 个渲染器覆写：
 * 1. `#181818` 碳黑悬浮胶囊底栏 + `#262626` 激活胶囊 + `#FF5A36` 珊瑚红图标文字；
 * 2. `#1E1E1E` 暗轨分段器 + `#393939` 激活块；
 * 3. 左上角暖珊瑚聚光灯（账单）与暗碳微光（想法）入口方块；
 * 4. 18dp 暗碳微光内边面板。
 */
internal object SubsComponentOverrides : UiComponentOverrides {
    @Composable
    override fun NavigationBar(items: List<NavBarItemData>, modifier: Modifier) {
        val isDark = QingjiDesign.isDark
        val colors = MaterialTheme.colorScheme
        CapsuleNavigationBar(
            items = items,
            modifier = modifier,
            trackColor = if (isDark) SubsPalette.DarkNav else SubsPalette.LightNav,
            pillColor = if (isDark) SubsPalette.DarkActiveNav else SubsPalette.LightSpotlightStart,
            pillBorderColor = if (isDark) SubsPalette.DarkHairline else SubsPalette.LightLine,
            borderColor = QingjiDesign.surface.cardBorderColor,
            selectedContentColor = colors.primary,
            unselectedContentColor = colors.onSurfaceVariant,
            shadowElevation = if (isDark) 2.dp else 4.dp,
        )
    }

    @Composable
    override fun StatusTabStrip(
        tabs: List<StatusTabData>,
        activeKey: String,
        trailing: @Composable () -> Unit,
        onPick: (String) -> Unit,
        pageProgress: (() -> Float)?,
    ) {
        val isDark = QingjiDesign.isDark
        val trackBg = if (isDark) SubsPalette.DarkSegTrack else SubsPalette.LightSegTrack
        val pillBg = if (isDark) SubsPalette.DarkSegActive else MaterialTheme.colorScheme.surface
        val pillBorder = if (isDark) SubsPalette.DarkHairline else SubsPalette.LightLine
        val selectedIndex = tabs.indexOfFirst { it.key == activeKey }.coerceAtLeast(0)
        // 大字号下等分槽位放不下完整标签：改为内容宽度并允许横向滚动，避免文字被裁切。
        val scrollableTabs = LocalDensity.current.fontScale > 1.15f
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                color = trackBg,
                border = BorderStroke(1.dp, QingjiDesign.surface.cardBorderColor),
            ) {
                val statusTabs: @Composable () -> Unit = {
                    MeasuredSlidingPillRow(
                        itemCount = tabs.size,
                        selectedIndex = selectedIndex,
                        pillColor = pillBg,
                        pillRadius = 9.dp,
                        pillBorderColor = pillBorder,
                        spacing = 4.dp,
                        continuousProgress = pageProgress,
                        equalWidth = !scrollableTabs,
                        modifier = if (scrollableTabs) Modifier else Modifier.fillMaxWidth().padding(4.dp),
                    ) { index, slotModifier ->
                        val tab = tabs[index]
                        SubsStatusTabItem(tab = tab, active = tab.key == activeKey, onPick = onPick, modifier = slotModifier)
                    }
                }
                if (scrollableTabs) {
                    Box(Modifier.fillMaxWidth().padding(4.dp).horizontalScroll(rememberScrollState())) {
                        statusTabs()
                    }
                } else {
                    statusTabs()
                }
            }
            trailing()
        }
    }

    @Composable
    override fun EntryTile(
        title: String,
        lines: List<String>,
        onClick: () -> Unit,
        modifier: Modifier,
        icon: (@Composable (Color) -> Unit)?,
        tone: EntryTileStyleTone,
        chevron: @Composable () -> Unit,
    ) {
        val isDark = QingjiDesign.isDark
        val spotlight = tone == EntryTileStyleTone.Peach
        val brush = when {
            spotlight && isDark -> Brush.radialGradient(
                colors = listOf(SubsPalette.DarkSpotlightStart, SubsPalette.DarkSpotlightEnd),
                center = Offset(0f, 0f),
                radius = 520f,
            )
            spotlight -> Brush.linearGradient(listOf(SubsPalette.LightSpotlightStart, SubsPalette.LightSpotlightEnd))
            isDark -> Brush.linearGradient(listOf(SubsPalette.DarkKpiStart, SubsPalette.DarkKpiEnd))
            else -> Brush.linearGradient(listOf(SubsPalette.LightKpiStart, SubsPalette.LightKpiEnd))
        }
        val accent = when {
            spotlight && isDark -> SubsPalette.Green
            spotlight -> SubsPalette.GreenLightInk
            isDark -> SubsPalette.Blue
            else -> SubsPalette.BlueLightInk
        }
        val shape = RoundedCornerShape(QingjiDesign.shapes.groupCardRadius)
        Box(
            modifier = modifier
                .clip(shape)
                .background(brush)
                .border(1.dp, QingjiDesign.surface.cardBorderColor, shape)
                .clickable(onClick = onClick)
                .padding(QingjiSpacing.CardPadding),
        ) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (icon != null) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { icon(accent) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val slots = if (lines.size >= 2) lines else lines + List(2 - lines.size) { "" }
                    slots.forEachIndexed { idx, line ->
                        Text(
                            text = line.ifEmpty { " " },
                            style = if (idx == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
                            color = if (idx == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) { chevron() }
                }
            }
        }
    }

    @Composable
    override fun SectionCard(modifier: Modifier, content: @Composable () -> Unit) {
        val surface = QingjiDesign.surface
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(QingjiDesign.shapes.groupCardRadius),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(surface.cardBorderWidth, surface.cardBorderColor),
        ) {
            Box(Modifier.padding(horizontal = QingjiSpacing.CardPadding, vertical = 12.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SubsStatusTabItem(tab: StatusTabData, active: Boolean, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val target = remember { BringIntoViewRequester() }
    LaunchedEffect(active) { if (active) target.bringIntoView() }
    val textColor by animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 150),
        label = "subsTabTint",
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
            color = textColor,
            badge = badge?.let { if (it > 99) "99+" else it.toString() },
            badgeColor = if (tab.alertDot) QingjiDesign.colors.notifyDot else textColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
        )
    }
}
