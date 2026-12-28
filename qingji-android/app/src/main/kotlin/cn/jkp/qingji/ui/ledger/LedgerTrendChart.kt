package cn.jkp.qingji.ui.ledger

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
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.ui.components.DateStepButton
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor

@Composable
internal fun LedgerTrendCard(
    series: TrendSeries, metric: TrendMetric, grains: List<TrendGrain>, selected: Int,
    onMetric: (TrendMetric) -> Unit, onGrain: (TrendGrain) -> Unit,
    onSelect: (Int) -> Unit, onOpen: (TrendBucket) -> Unit,
) {
    val buckets = series.buckets
    val bucket = buckets[selected]
    val empty = when (metric) {
        TrendMetric.EXPENSE -> buckets.none { it.expense > 0 }
        TrendMetric.INCOME -> buckets.none { it.income > 0 }
        else -> series.isEmpty
    }
    StatsCard("trendCard") {
        StatTabs(TrendMetric.entries.map(::metricLabel), metric.ordinal, "trend-metric") {
            onMetric(TrendMetric.entries[it])
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            when (metric) {
                TrendMetric.COMPARE -> Legend("支出", "收入")
                TrendMetric.NET -> Legend("负结余", "正结余")
                else -> Text(metricLabel(metric) + "趋势", style = MaterialTheme.typography.titleMedium)
            }
            PickerPill(series.grain, grains, ::grainLabel, "统计粒度", "trend-grain", onGrain)
        }
        if (empty) {
            val type = when (metric) {
                TrendMetric.EXPENSE, TrendMetric.INCOME -> metricLabel(metric)
                else -> "账目"
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 180.dp), contentAlignment = Alignment.Center) {
                Text("这段时间没有$type", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            TrendCanvas(series, metric, selected, onSelect)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                DateStepButton("上一时段", true, selected > 0, 20.dp) { onSelect(selected - 1) }
                val enabled = when (metric) {
                    TrendMetric.INCOME -> bucket.income > 0
                    TrendMetric.EXPENSE -> bucket.expense > 0
                    else -> bucket.hasEntries
                }
                val readoutStyle = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
                Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("trendReadout")
                    .clickable(enabled, onClickLabel = "查看账目") { onOpen(bucket) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center) {
                    Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(bucket.caption(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (metric == TrendMetric.EXPENSE || metric == TrendMetric.COMPARE) {
                            Text("支出 ¥${displayMoney(bucket.expense)}", textAlign = TextAlign.Center, style = readoutStyle,
                                color = expenseColor())
                        }
                        if (metric == TrendMetric.INCOME || metric == TrendMetric.COMPARE) {
                            Text("收入 ¥${displayMoney(bucket.income)}", textAlign = TextAlign.Center, style = readoutStyle,
                                color = incomeColor())
                        }
                        if (metric == TrendMetric.NET) {
                            val net = bucket.value(metric)
                            Text("结余 ${balanceText(net)}", textAlign = TextAlign.Center, style = readoutStyle,
                                color = balanceColor(net))
                        }
                    }
                    if (enabled) QingjiChevron(Modifier.size(16.dp))
                }
                DateStepButton("下一时段", false, selected < buckets.lastIndex, 20.dp) { onSelect(selected + 1) }
            }
        }
    }
}

internal fun TrendBucket.caption(): String = when {
    start == end -> "${start.monthValue} 月 ${start.dayOfMonth} 日"
    start.year != end.year -> StatsPeriod(start, end).dateLabel()
    else -> "${start.shortDate()} – ${end.shortDate()}"
}

@Composable
private fun Legend(outgoing: String, incoming: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LegendItem(outgoing, expenseColor())
        LegendItem(incoming, incomeColor())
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
