package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.DisplayPoint
import cn.jkp.qingji.domain.structured.chartPoints
import cn.jkp.qingji.domain.structured.formatBasisPoints
import cn.jkp.qingji.domain.structured.tableView
import kotlin.math.abs
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.smallMetadata
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

/**
 * 柱状、折线与饼图均本地绘制。文字说明始终给出数值，颜色不是唯一信息；
 * 饼图数据非法时退回表格，空数据只显示空态。
 */
@Composable
internal fun ChartBlock(view: CatalogView, style: ChartStyle, columns: List<String>? = null) {
    val points = chartPoints(view, style)
    if (points == null) {
        if (style == ChartStyle.Pie && view.rows.isNotEmpty()) {
            ViewTableBlock(view, view.columns)
        } else {
            DataCard {
                Text("暂无数据", style = MaterialTheme.typography.metadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("structured-chart-empty"))
            }
        }
        return
    }
    val summary = points.joinToString(" · ") { point ->
        point.label + " " + point.text + (point.shareBp?.let { " " + formatBasisPoints(it) } ?: "")
    }
    var showTable by rememberSaveable(view, style) { mutableStateOf(false) }
    val table = columns?.let { tableView(view, it) }
    DataCard(contentPadding = PaddingValues(0.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(view.label, Modifier.weight(1f).padding(vertical = 14.dp),
                style = MaterialTheme.typography.titleMedium)
            if (table != null) DisableSelection {
                CopyTableButton(table.columns.map { it.label }, table.rows, Modifier.width(72.dp))
                TextButton(onClick = { showTable = !showTable }) {
                    Text(if (showTable) "查看图表" else "查看表格", fontWeight = SecondaryActionWeight, color = MaterialTheme.colorScheme.tertiary)
                }
            }
        }
        if (showTable && table != null) {
            TableGrid(table.columns.map { it.label }, table.rows, table.columns.map { it.numeric }, standalone = false)
        } else {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 18.dp)
                    .testTag("structured-chart").semantics { contentDescription = "图表：$summary" },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (style) {
                    ChartStyle.Bar -> BarChart(points)
                    ChartStyle.Line -> {
                        LineChart(points)
                        Text(summary, style = MaterialTheme.typography.smallMetadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ChartStyle.Pie -> PieChart(points)
                }
            }
        }
    }
}

@Composable
private fun BarChart(points: List<DisplayPoint>) {
    val largest = points.maxOf { abs(it.value.toDouble()) }.coerceAtLeast(1.0)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        points.forEach { point ->
            val fraction = (abs(point.value.toDouble()) / largest).toFloat()
            val tint = if (point.value < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(point.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(point.text + (point.shareBp?.let { "  ·  " + formatBasisPoints(it) } ?: ""),
                        Modifier.widthIn(max = 190.dp), textAlign = TextAlign.End,
                        style = MaterialTheme.typography.labelLarge)
                }
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.065f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction)
                        .background(tint, RoundedCornerShape(50)))
                }
            }
        }
    }
}

@Composable
private fun LineChart(points: List<DisplayPoint>) {
    val color = MaterialTheme.colorScheme.tertiary
    val zero = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 6.dp).height(120.dp).testTag("structured-line")) {
        val values = points.map { it.value.toFloat() }
        val min = values.min()
        val max = values.max()
        val span = (max - min).takeIf { it != 0f } ?: 1f
        fun x(index: Int) = if (points.size == 1) size.width / 2f else size.width * index / (points.size - 1)
        fun y(value: Float) = if (min == max) size.height / 2f else size.height - (value - min) / span * size.height
        for (step in 1..3) {
            val gridY = size.height * step / 4f
            drawLine(zero, Offset(0f, gridY), Offset(size.width, gridY), 1.dp.toPx())
        }
        drawLine(zero, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        if (min < 0f && max > 0f) drawLine(zero, Offset(0f, y(0f)), Offset(size.width, y(0f)), 1.dp.toPx())
        val path = Path()
        points.indices.forEach { index ->
            val point = Offset(x(index), y(values[index]))
            if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
        points.indices.forEach { index ->
            drawCircle(color, radius = 3.dp.toPx(), center = Offset(x(index), y(values[index])))
        }
    }
    Row(Modifier.fillMaxWidth()) {
        points.forEach { point ->
            Text(
                point.label,
                style = MaterialTheme.typography.smallMetadata,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PieChart(points: List<DisplayPoint>) {
    val palette = listOf(
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.error,
        MaterialTheme.colorScheme.onSurfaceVariant,
        MaterialTheme.colorScheme.outline,
    )
    val total = points.sumOf { it.value }.coerceAtLeast(1L)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Canvas(Modifier.size(112.dp).testTag("structured-pie")) {
            var start = -90f
            points.forEachIndexed { index, point ->
                val sweep = point.value.toFloat() / total * 360f
                drawArc(palette[index % palette.size], start, sweep, useCenter = false,
                    topLeft = Offset(10.dp.toPx(), 10.dp.toPx()),
                    size = Size(size.width - 20.dp.toPx(), size.height - 20.dp.toPx()),
                    style = Stroke(width = 18.dp.toPx()))
                start += sweep
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            points.forEachIndexed { index, point ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp))
                        .background(palette[index % palette.size]))
                    Column(Modifier.weight(1f)) {
                        Text(point.label, style = MaterialTheme.typography.metadata)
                        Text(point.text, style = MaterialTheme.typography.bodyMedium)
                    }
                    point.shareBp?.let {
                        Text(formatBasisPoints(it), style = MaterialTheme.typography.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
