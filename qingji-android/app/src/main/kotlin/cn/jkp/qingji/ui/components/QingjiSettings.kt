package cn.jkp.qingji.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.QingjiSpacing
import java.util.Locale

/**
 * 设置页分组容器：卡外小号灰字标题 + 合并白底圆角卡片，组内用 [SettingsDivider] 分隔。
 */
@Composable
fun SettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surface = QingjiDesign.surface
    val shapes = QingjiDesign.shapes
    Column(modifier.fillMaxWidth()) {
        Text(
            text = title,
            modifier = Modifier.padding(start = QingjiSpacing.GapXs, bottom = QingjiSpacing.GapSm),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(shapes.groupCardRadius),
            color = MaterialTheme.colorScheme.surface.copy(alpha = surface.cardAlpha),
            border = BorderStroke(surface.cardBorderWidth, surface.cardBorderColor),
            shadowElevation = surface.cardElevation,
        ) {
            Column(content = content)
        }
    }
}

@Composable
fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = QingjiSpacing.CardPadding),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/**
 * 设置页统一行项：纯文字左对齐，右侧支持次要值文本、右箭头或自定义控件（如 Switch）。
 */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingText: String? = null,
    showChevron: Boolean = false,
    destructive: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val rowModifier = modifier
        .fillMaxWidth()
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .heightIn(min = 52.dp)
        .padding(horizontal = QingjiSpacing.CardPadding, vertical = QingjiSpacing.CompactRowVertical)
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val hasTrailing = trailing != null || !trailingText.isNullOrBlank() || showChevron
        if (hasTrailing) {
            Spacer(Modifier.width(QingjiSpacing.CardPadding))
            if (trailing != null) {
                trailing()
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapXs),
                ) {
                    if (!trailingText.isNullOrBlank()) {
                        Text(
                            text = trailingText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (showChevron) {
                        QingjiChevron(Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

/** 将字节数格式化为人类可读的容量文本。 */
fun formatByteSize(bytes: Long): String = when {
    bytes <= 0L -> "暂无记录"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${(bytes + 512L) / 1024L} KB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
