package cn.jkp.qingji.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiChipColors
import cn.jkp.qingji.ui.components.QingjiFilterChip
import cn.jkp.qingji.ui.components.SettingsGroup
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.pack.UiPackMeta
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor

/** 独立的「主题与风格」设置页：提供当前视觉实时预览、多套界面风格切换与明暗模式设置。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearanceScreen(
    theme: String,
    onThemeChange: (String) -> Unit,
    uiStyle: String,
    availableStyles: List<UiPackMeta>,
    onUiStyleChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth().testTag("appearanceScreen"),
        contentPadding = PaddingValues(
            start = QingjiSpacing.PageHorizontal,
            top = QingjiSpacing.GapMd,
            end = QingjiSpacing.PageHorizontal,
            bottom = QingjiSpacing.ListBottom,
        ),
        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapLg),
    ) {
        item { AppearanceLivePreviewCard(activeStyle = availableStyles.firstOrNull { it.id == uiStyle }, theme = theme) }

        if (availableStyles.isNotEmpty()) {
            item {
                Text(
                    text = "界面风格",
                    modifier = Modifier.padding(start = QingjiSpacing.GapXs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(availableStyles, key = { it.id }) { pack ->
                StylePackOptionCard(
                    pack = pack,
                    selected = pack.id == uiStyle,
                    onClick = { onUiStyleChange(pack.id) },
                )
            }
        }

        item {
            SettingsGroup("深浅模式") {
                Column(
                    modifier = Modifier.padding(QingjiSpacing.CardPadding),
                    verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                ) {
                    Text("明暗切换与界面风格独立生效", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                    ) {
                        listOf("跟随系统", "浅色", "深色").forEach { mode ->
                            QingjiFilterChip(mode, theme == mode, { onThemeChange(mode) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceLivePreviewCard(activeStyle: UiPackMeta?, theme: String) {
    val surface = QingjiDesign.surface
    val shapes = QingjiDesign.shapes
    val semantic = QingjiDesign.colors
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(shapes.groupCardRadius),
        color = colors.surface.copy(alpha = surface.cardAlpha),
        border = BorderStroke(surface.cardBorderWidth, surface.cardBorderColor),
        shadowElevation = surface.cardElevation,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(QingjiSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = activeStyle?.displayName ?: "当前风格",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "明暗：$theme · ${if (QingjiDesign.isDark) "深色" else "浅色"}渲染中",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(colors.primary, colors.tertiary, semantic.income, semantic.expense).forEach { swatch ->
                        Box(Modifier.size(14.dp).clip(CircleShape).background(swatch))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    QingjiChip("进行中", QingjiChipColors(semantic.taskStatus.inProgress.container, semantic.taskStatus.inProgress.content))
                    QingjiChip("已完成", QingjiChipColors(semantic.taskStatus.done.container, semantic.taskStatus.done.content))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("−¥35.00", style = MaterialTheme.typography.labelLarge, color = expenseColor())
                    Text("+¥120.00", style = MaterialTheme.typography.labelLarge, color = incomeColor())
                }
            }
        }
    }
}

@Composable
private fun StylePackOptionCard(
    pack: UiPackMeta,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val surface = QingjiDesign.surface
    val shapes = QingjiDesign.shapes
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .semantics { this.selected = selected },
        shape = RoundedCornerShape(shapes.groupCardRadius),
        color = colors.surface.copy(alpha = surface.cardAlpha),
        border = BorderStroke(
            width = if (selected) 2.dp else surface.cardBorderWidth,
            color = if (selected) colors.primary else surface.cardBorderColor,
        ),
        // 选中态只靠加粗主色描边与「当前」胶囊表达：半透明磨砂底再叠 elevation 阴影，阴影会从底
        // 下透出并在卡片中部留下内缩一圈的亮带（Dawn 浅色卡底 0.78 时实测 239 vs 250 两档灰阶）。
        shadowElevation = surface.cardElevation,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(QingjiSpacing.CardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = pack.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = pack.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (selected) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(shapes.chipRadius))
                        .background(colors.primary)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("当前", style = MaterialTheme.typography.labelSmall, color = colors.onPrimary)
                }
            }
        }
    }
}
