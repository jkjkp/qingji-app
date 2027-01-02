package cn.jkp.qingji.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.ledger.TrendMetric
import cn.jkp.qingji.domain.ledger.displayMoney
import cn.jkp.qingji.ui.theme.chartPalette
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor

@Composable
internal fun TrendReadout(
    points: List<TrendPoint>, metric: TrendMetric, selected: Int, onSelect: (Int) -> Unit,
    enabled: Boolean = true, onOpen: (() -> Unit)? = null,
) {
    val point = points[selected]
    val palette = chartPalette()
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        DateStepButton("上一时段", true, selected > 0, 20.dp) { onSelect(selected - 1) }
        val readoutStyle = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
        Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("trendReadout")
            .then(if (onOpen == null) Modifier else Modifier.clickable(enabled, onClickLabel = "查看账目", onClick = onOpen)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center) {
            Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(point.caption, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (metric == TrendMetric.EXPENSE || metric == TrendMetric.COMPARE) {
                    Text("支出 ¥${displayMoney(point.value)}", textAlign = TextAlign.Center, style = readoutStyle,
                        color = palette.expense)
                }
                if (metric == TrendMetric.INCOME || metric == TrendMetric.COMPARE) {
                    val income = if (metric == TrendMetric.COMPARE) point.income else point.value
                    Text("收入 ¥${displayMoney(income)}", textAlign = TextAlign.Center, style = readoutStyle,
                        color = palette.income)
                }
                if (metric == TrendMetric.NET) {
                    val net = point.value
                    Text("结余 ${balanceText(net)}", textAlign = TextAlign.Center, style = readoutStyle,
                        color = palette.balanceColor(net, MaterialTheme.colorScheme.onSurface))
                }
            }
            if (enabled && onOpen != null) QingjiChevron(Modifier.size(16.dp))
        }
        DateStepButton("下一时段", false, selected < points.lastIndex, 20.dp) { onSelect(selected + 1) }
    }
}

@Composable
internal fun TrendLegend(outgoing: String, incoming: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LegendItem(outgoing, chartPalette().expense)
        LegendItem(incoming, chartPalette().income)
    }
}

@Composable
private fun LegendItem(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).background(color, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun balanceColor(value: Long): Color = when {
    value > 0 -> incomeColor()
    value < 0 -> expenseColor()
    else -> MaterialTheme.colorScheme.onSurface
}

/**
 * 结余 = 收入 − 支出，符号自己说明方向：正数是这个月剩下的，负数是花超的。
 *
 * 之前这一栏叫「净支出」、符号取反，负值时还得改名成「结余」，同一笔数出现两个名字（用户
 * 2026-12-10 指出三个指标字面有歧义）。现在账单页第三栏和统计页读数共用「结余 + 带符号金额」，
 * 名字只出现一次，方向交给正负号。
 */
internal fun balanceText(value: Long): String = when {
    value > 0 -> "+¥${displayMoney(value)}"
    value < 0 -> "−¥${displayMoney(-value)}"
    else -> "¥${displayMoney(0)}"
}
