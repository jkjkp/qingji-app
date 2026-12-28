package cn.jkp.qingji.ui.packs.dawn

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.designsystem.primitives.CapsuleNavigationBar
import cn.jkp.qingji.ui.designsystem.primitives.EntryTileStyleTone
import cn.jkp.qingji.ui.designsystem.primitives.MeasuredSlidingPillRow
import cn.jkp.qingji.ui.designsystem.primitives.NavBarItemData
import cn.jkp.qingji.ui.designsystem.primitives.StatusTabData
import cn.jkp.qingji.ui.designsystem.primitives.UiComponentOverrides
import cn.jkp.qingji.ui.theme.QingjiSpacing

/**
 * Dawn 风格 4 个结构级渲染器覆写：
 * 1. 悬浮胶囊底栏 + 单一滑动胶囊（两级明度差、零闪烁）；
 * 2. 磨砂轨道胶囊三状态标签（1:1 跟手滑动联动）；
 * 3. 渐变 Bento 入口方块（配细竖条刻度）；
 * 4. 24dp 磨砂分组外卡。
 */
internal object DawnComponentOverrides : UiComponentOverrides {
    @Composable
    override fun NavigationBar(items: List<NavBarItemData>, modifier: Modifier) {
        val isDark = QingjiDesign.isDark
        val colors = MaterialTheme.colorScheme
        CapsuleNavigationBar(
            items = items,
            modifier = modifier,
            trackColor = if (isDark) DawnPalette.NavTrackDark else DawnPalette.NavTrackLight,
            pillColor = if (isDark) DawnPalette.NavPillDark else DawnPalette.NavPillLight,
            pillBorderColor = if (isDark) DawnPalette.NavPillBorderDark else DawnPalette.NavPillBorderLight,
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
        val surface = QingjiDesign.surface
        val isDark = QingjiDesign.isDark
        val trackColor = if (isDark) DawnPalette.SegTrackDark else DawnPalette.SegTrackLight
        val pillColor = if (isDark) DawnPalette.SegPillDark else DawnPalette.SegPillLight
        val pillBorder = if (isDark) DawnPalette.NavPillBorderDark else DawnPalette.NavPillBorderLight
        val selectedIndex = tabs.indexOfFirst { it.key == activeKey }.coerceAtLeast(0)
        // 大字号下等分槽位放不下完整标签：改为内容宽度并允许横向滚动，避免文字被裁切。
        val scrollableTabs = LocalDensity.current.fontScale > 1.15f

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(20.dp),
                color = trackColor,
                border = BorderStroke(surface.cardBorderWidth, surface.cardBorderColor),
            ) {
                val statusTabs: @Composable () -> Unit = {
                    MeasuredSlidingPillRow(
                        itemCount = tabs.size,
                        selectedIndex = selectedIndex,
                        pillColor = pillColor,
                        pillRadius = 16.dp,
                        pillBorderColor = pillBorder,
                        spacing = 4.dp,
                        continuousProgress = pageProgress,
                        equalWidth = !scrollableTabs,
                        modifier = if (scrollableTabs) Modifier else Modifier.fillMaxWidth().padding(4.dp),
                    ) { index, slotModifier ->
                        val tab = tabs[index]
                        DawnStatusTabPill(
                            tab = tab,
                            active = tab.key == activeKey,
                            onPick = onPick,
                            modifier = slotModifier,
                        )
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
        DawnGradientEntryTile(title, lines, onClick, modifier, icon, tone, chevron)
    }

    @Composable
    override fun SectionCard(modifier: Modifier, content: @Composable () -> Unit) {
        val surface = QingjiDesign.surface
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(QingjiDesign.shapes.groupCardRadius),
            color = MaterialTheme.colorScheme.surface.copy(alpha = surface.cardAlpha),
            border = BorderStroke(surface.cardBorderWidth, surface.cardBorderColor),
            shadowElevation = surface.cardElevation,
        ) {
            Box(Modifier.padding(horizontal = QingjiSpacing.CardPadding, vertical = 12.dp)) {
                content()
            }
        }
    }
}
