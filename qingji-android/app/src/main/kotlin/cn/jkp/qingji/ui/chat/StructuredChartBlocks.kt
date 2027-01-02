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
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import cn.jkp.qingji.domain.ledger.TrendMetric
import cn.jkp.qingji.ui.components.AnalysisBar
import cn.jkp.qingji.ui.components.TrendCanvas
import cn.jkp.qingji.ui.components.TrendLegend
import cn.jkp.qingji.ui.components.TrendPoint
import cn.jkp.qingji.ui.components.TrendReadout
import cn.jkp.qingji.ui.theme.chartPalette
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.DisplayPoint
import cn.jkp.qingji.domain.structured.chartPoints
import cn.jkp.qingji.domain.structured.formatBasisPoints
import cn.jkp.qingji.domain.structured.tableView
import kotlin.math.abs
import cn.jkp.qingji.ui.theme.metadata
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
                    ChartStyle.Bar -> BarChart(view, points)
                    ChartStyle.Line, ChartStyle.Grouped, ChartStyle.Diverging -> TrendChart(view, style, points)
                    ChartStyle.Pie -> PieChart(points)
                }
            }
        }
    }
}

@Composable
private fun BarChart(view: CatalogView, points: List<DisplayPoint>) {
    val largest = points.maxOf { abs(it.value.toDouble()) }.coerceAtLeast(1.0)
    val palette = chartPalette()
    val categorical = view.alias == "categories" || view.alias == "category_rank"
    points.forEachIndexed { index, point ->
        val color = when {
            view.alias == "cash_flow" -> if (index % 2 == 0) palette.income else palette.expense
            view.alias == "income_trend" -> palette.income
            view.alias == "balance" -> palette.balanceColor(point.value, MaterialTheme.colorScheme.onSurface)
            point.value < 0 -> palette.income
            categorical -> palette.category(index)
            else -> palette.expense
        }
        AnalysisBar(point.label, point.text, point.shareBp?.let(::formatBasisPoints),
            (abs(point.value.toDouble()) / largest).toFloat(), color, "chart-bar-$index",
            amountColor = if (categorical && point.value >= 0) MaterialTheme.colorScheme.onSurface else color)
    }
}

@Composable
private fun TrendChart(view: CatalogView, style: ChartStyle, points: List<DisplayPoint>) {
    val metric = when {
        style == ChartStyle.Grouped -> TrendMetric.COMPARE
        style == ChartStyle.Diverging || view.alias == "balance" -> TrendMetric.NET
        view.alias == "income_trend" -> TrendMetric.INCOME
        else -> TrendMetric.EXPENSE
    }
    val series = remember(points) {
        points.map { TrendPoint(it.label.substringBefore(" 至 "), it.label, it.value, it.income ?: 0) }
    }
    var selected by rememberSaveable(view, style) {
        mutableIntStateOf(series.indices.maxBy { maxOf(abs(series[it].value), series[it].income) })
    }
    if (metric == TrendMetric.COMPARE) TrendLegend("支出", "收入")
    if (style == ChartStyle.Diverging) TrendLegend("负结余", "正结余")
    TrendCanvas(series, metric, selected, { selected = it }, view.label, bars = style != ChartStyle.Line)
    TrendReadout(series, metric, selected, { selected = it })
}

@Composable
private fun PieChart(points: List<DisplayPoint>) {
    val palette = chartPalette()
    val colors = remember(palette, points.size) { List(points.size, palette::category) }
    val total = points.sumOf { it.value }.coerceAtLeast(1L)
    val separate = points.count { it.value > 0 } > 1
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Canvas(Modifier.size(112.dp).testTag("structured-pie")) {
            // 中线处留约 1dp 缝隙，极小扇区最多让出自身的两成。单个非零项保持整环。
            val radius = size.minDimension / 2 - 10.dp.toPx()
            val halfGap = if (separate) Math.toDegrees((.5.dp.toPx() / radius).toDouble()).toFloat() else 0f
            var start = -90f
            points.forEachIndexed { index, point ->
                val sweep = point.value.toFloat() / total * 360f
                val inset = minOf(halfGap, sweep * .1f)
                drawArc(colors[index], start + inset, sweep - 2 * inset, useCenter = false,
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
                        .background(colors[index]))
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
