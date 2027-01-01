package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.ui.components.TrendCanvas
import cn.jkp.qingji.ui.components.TrendLegend
import cn.jkp.qingji.ui.components.TrendPoint
import cn.jkp.qingji.ui.components.TrendReadout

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
                TrendMetric.COMPARE -> TrendLegend("支出", "收入")
                TrendMetric.NET -> TrendLegend("负结余", "正结余")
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
            val points = remember(series, metric) {
                buckets.map {
                    val label = when {
                        series.grain != TrendGrain.MONTH -> it.start.shortDate()
                        series.period.days > 366 -> "${it.start.year % 100}/${it.start.monthValue}"
                        else -> "${it.start.monthValue}月"
                    }
                    TrendPoint(label, it.caption(), if (metric == TrendMetric.COMPARE) it.expense else it.value(metric), it.income)
                }
            }
            TrendCanvas(points, metric, selected, onSelect, metricLabel(metric))
            val enabled = when (metric) {
                TrendMetric.INCOME -> bucket.income > 0
                TrendMetric.EXPENSE -> bucket.expense > 0
                else -> bucket.hasEntries
            }
            TrendReadout(points, metric, selected, onSelect, enabled) { onOpen(bucket) }
        }
    }
}

internal fun TrendBucket.caption(): String = when {
    start == end -> "${start.monthValue} 月 ${start.dayOfMonth} 日"
    start.year != end.year -> StatsPeriod(start, end).dateLabel()
    else -> "${start.shortDate()} – ${end.shortDate()}"
}
