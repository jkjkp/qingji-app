package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.ChevronDirection
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.components.QingjiOutlinedButton
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.sectionTitle

/** 「今天 / 明天」为空时的紧凑单行纯展示占位，稳住时间锚点且不额外撑高版面。 */
@Composable
internal fun EmptyDaySectionRow(title: String) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.sectionTitle, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "暂无安排",
                Modifier.padding(start = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(
            Modifier.padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
            thickness = 0.8.dp,
        )
    }
}

/** 极简 1.5dp 细线圆勾图标（沿用轻记方案 2 细线语言，不引入 emoji）。 */
@Composable
private fun CheckCircleIcon(color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        drawCircle(color = color, radius = (size.minDimension - stroke) / 2f, style = Stroke(stroke))
        drawLine(color, Offset(size.width * .28f, size.height * .52f), Offset(size.width * .44f, size.height * .67f), stroke)
        drawLine(color, Offset(size.width * .44f, size.height * .67f), Offset(size.width * .73f, size.height * .35f), stroke)
    }
}

/** 分段头：名称 + 数量 + 折叠箭头（满足 48dp 触控高度；收起态底部补细分隔线以统一列表节奏）。 */
@Composable
internal fun SectionHead(title: String, count: Int, collapsed: Boolean, onToggle: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(onClickLabel = if (collapsed) "展开$title" else "收起$title") { onToggle() }
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (collapsed) 12.dp else 6.dp)
                .semantics { heading() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.sectionTitle, color = MaterialTheme.colorScheme.onSurface)
            Text("  $count", style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
            QingjiChevron(
                modifier = Modifier.padding(start = 8.dp).size(16.dp),
                direction = if (collapsed) ChevronDirection.End else ChevronDirection.Down,
                contentDescription = if (collapsed) "已折叠" else "已展开",
            )
        }
        if (collapsed) {
            HorizontalDivider(
                Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
                thickness = 0.8.dp,
            )
        }
    }
}

@Composable
internal fun EmptyBlock(
    title: String,
    subtitle: String,
    showCheckIcon: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (showCheckIcon) {
            CheckCircleIcon(accentGreen(), Modifier.padding(bottom = 14.dp).size(40.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (subtitle.isNotBlank()) {
            Text(subtitle, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actionLabel != null && onAction != null) {
            QingjiOutlinedButton(actionLabel, onAction, Modifier.padding(top = 20.dp))
        }
    }
}

/** 逾期页 ≥ 2 项时的顶部单行批量工具栏，去掉多余解释文案，左右平衡。 */
@Composable
internal fun OverdueBatchBar(count: Int, onPostponeAll: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("共 $count 项", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.heightIn(min = 48.dp)
                    .clickable(onClickLabel = "全部推迟到今天", onClick = onPostponeAll)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Text(
                        "全部推迟到今天",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
    }
}
