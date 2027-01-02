package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.agent.structured.ModelBlock
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.DisplayMetric
import cn.jkp.qingji.domain.structured.metricView
import cn.jkp.qingji.domain.structured.tableView
import cn.jkp.qingji.ui.theme.chartPalette
import cn.jkp.qingji.ui.theme.isDarkScheme
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.sectionTitle

/** 指标只显示目录给的数值与单位，不在界面重算；相邻指标并排成一条。 */
@Composable
internal fun MetricStrip(views: List<CatalogView>, topGap: Dp = 0.dp) {
    val palette = chartPalette()
    val neutral = MaterialTheme.colorScheme.onSurface
    val metrics = views.mapNotNull { view ->
        val metric = metricView(view) ?: return@mapNotNull null
        val value = view.value ?: return@mapNotNull null
        metric to when {
            view.unit != "fen" -> neutral
            view.alias == "income" -> palette.income
            view.alias == "spend" -> palette.expense
            view.alias == "net" -> palette.balanceColor(value, neutral)
            value < 0 -> palette.expense
            else -> neutral
        }
    }
    if (metrics.isEmpty()) return
    // 大字体下三列并排放不下完整金额，退回逐行排列，保证数值不被裁掉。
    val scale = LocalDensity.current.fontScale
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val amountStyle = MaterialTheme.typography.titleLarge.copy(
        fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    DataCard(topGap = topGap) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cellWidth = (constraints.maxWidth - with(LocalDensity.current) { 8.dp.roundToPx() } * (metrics.size - 1)) / metrics.size
            val stacked = scale > 1.2f || metrics.any { (metric, _) ->
                measurer.measure(AnnotatedString(metric.valueText), style = amountStyle).size.width > cellWidth
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    metrics.forEach { (metric, color) ->
                        Text(metric.label, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.metadata)
                        Text(metric.valueText, fontWeight = FontWeight.SemiBold, color = color)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    metrics.forEach { (metric, color) ->
                        MetricCell(metric, color, amountStyle, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCell(metric: DisplayMetric, color: Color, amountStyle: androidx.compose.ui.text.TextStyle, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            metric.label,
            style = MaterialTheme.typography.metadata,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            metric.valueText,
            style = amountStyle,
            color = color,
            maxLines = 1,
        )
    }
}

/**
 * 数据组件统一放进细描边卡片，与页面底色分开；正文、列表与引用仍直接排在内容区。
 * 深色下描边用半透明前景色提亮，否则与卡片底色几乎重合。
 */
@Composable
internal fun DataCard(
    topGap: Dp = 0.dp,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = topGap)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, dataCardBorder(), shape)
            .padding(contentPadding)
            .testTag("structured-data-card"),
        content = content,
    )
}

@Composable
private fun dataCardBorder() =
    if (isDarkScheme()) MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    else MaterialTheme.colorScheme.outlineVariant

/** 说明文字与数据卡之间多留 4dp；同一组数据卡之间维持 12dp。 */
internal val PROSE_TO_CARD_GAP = 4.dp

internal fun ModelBlock.isDataBlock(): Boolean = when (this) {
    is ModelBlock.ViewTable, is ModelBlock.StaticTable, is ModelBlock.Chart, is ModelBlock.RecordList -> true
    else -> false
}

/** 业务数据表只显示视图允许的列；整表在消息内横向滚动，不把页面撑宽。 */
@Composable
internal fun ViewTableBlock(view: CatalogView, requested: List<String>) {
    val table = tableView(view, requested) ?: return
    if (table.rows.isEmpty()) {
        DataCard {
            Text("暂无数据", style = MaterialTheme.typography.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("structured-table-empty"))
        }
        return
    }
    DataCard(contentPadding = PaddingValues(0.dp)) {
        TableGrid(table.columns.map { it.label }, table.rows, table.columns.map { it.numeric })
    }
}

/**
 * 静态文字表格与业务表格共用：表头中粗并带浅色底带，列宽固定，逐行同宽保证对齐；
 * 行间用细线分隔，业务表的金额与占比列右对齐。
 */
@Composable
internal fun TableGrid(
    headers: List<String>,
    rows: List<List<String>>,
    numeric: List<Boolean> = emptyList(),
    standalone: Boolean = true,
) {
    Column(Modifier.fillMaxWidth()) {
        if (standalone) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("数据明细", modifier = Modifier.padding(start = 14.dp).weight(1f),
                style = MaterialTheme.typography.sectionTitle)
            CopyTableButton(headers, rows, Modifier.width(76.dp))
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 表头底带与行线至少铺满卡片宽度，列多时再随内容横向滚动。
            val minRowWidth = maxWidth
            val cellWidth = (maxWidth / headers.size.coerceAtLeast(1))
                .coerceAtLeast((108 * LocalDensity.current.fontScale).dp)
            Column(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .testTag("structured-table"),
            ) {
                Row(
                    Modifier
                        .widthIn(min = minRowWidth)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)),
                ) {
                    headers.forEachIndexed { index, header ->
                        Text(
                            header,
                            textAlign = if (numeric.getOrNull(index) == true) TextAlign.End else TextAlign.Start,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            modifier = Modifier.width(cellWidth).padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
                rows.forEach { row ->
                    Column(Modifier.widthIn(min = minRowWidth)) {
                        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth()) {
                            row.forEachIndexed { index, cell ->
                                Text(
                                    if (index < headers.size) cell else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    textAlign = if (numeric.getOrElse(index) { false }) TextAlign.End else TextAlign.Start,
                                    modifier = Modifier.width(cellWidth).padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
