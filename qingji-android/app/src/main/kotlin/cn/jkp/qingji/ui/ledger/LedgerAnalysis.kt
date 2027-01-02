package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.ui.components.balanceText
import cn.jkp.qingji.ui.components.AnalysisBar
import cn.jkp.qingji.ui.theme.chartPalette
import kotlin.math.absoluteValue

internal const val CATEGORY_PREVIEW_COUNT = 5

/** Both queries are ordered by signed amount descending, then category ID. */
internal fun categoryPreview(amounts: List<CategoryAmount>, expanded: Boolean): List<CategoryAmount> =
    if (expanded) amounts else amounts.take(CATEGORY_PREVIEW_COUNT)

@Composable
internal fun LedgerAnalysis(
    stats: LedgerStatistics, names: Map<Long, String>, onOpen: (LedgerEntryEntity) -> Unit,
    onDetails: (BillSlice, Long) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var afterRefunds by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable(stats.period, afterRefunds) { mutableStateOf(false) }
    val palette = chartPalette()
    StatsCard("categoryBreakdown") {
        StatTabs(listOf("分类排行", "星期分布", "大额支出"), tab, "analysis", underline = true) { tab = it }
        when (tab) {
            0 -> {
                StatTabs(listOf("支出占比", "扣除退款"), if (afterRefunds) 1 else 0, "category") {
                    afterRefunds = it == 1
                }
                val rows = if (afterRefunds) stats.snapshot.afterRefunds else stats.snapshot.gross
                if (rows.isEmpty()) EmptySpending()
                else {
                    val peak = rows.maxOf { it.amount.absoluteValue }.coerceAtLeast(1)
                    categoryPreview(rows, expanded).forEachIndexed { index, row ->
                        val value = row.amount
                        val text = if (value < 0) balanceText(value) else "¥${displayMoney(value)}"
                        val share = if (afterRefunds) null else percentage(value, stats.total.expense)
                        AnalysisBar(row.name, text, share, value.absoluteValue.toFloat() / peak,
                            if (value < 0) palette.income else palette.category(index), "category-${row.id}",
                            amountColor = if (value < 0) palette.income else MaterialTheme.colorScheme.onSurface) {
                            onDetails(if (afterRefunds) BillSlice.AFTER_REFUNDS else BillSlice.CATEGORY, row.id)
                        }
                    }
                    if (rows.size > CATEGORY_PREVIEW_COUNT) {
                        TextButton(
                            onClick = { expanded = !expanded },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("categoryToggle"),
                        ) { Text(if (expanded) "收起" else "展开全部 ${rows.size} 项") }
                    }
                }
            }
            1 -> {
                Text("日均支出 · 包含未消费的日期", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val peak = stats.weekdays.maxOf { it.average ?: 0L }.coerceAtLeast(1)
                stats.weekdays.forEach { item ->
                    val day = item.day.value
                    val text = item.average?.let { "¥${displayMoney(it)}" } ?: "—"
                    AnalysisBar(weekdayName(day), text, if (item.count == 0L) "未覆盖" else "${item.count} 天",
                        (item.average ?: 0L).toFloat() / peak, palette.expense, "weekday-$day", item.total > 0) {
                        onDetails(BillSlice.WEEKDAY, day.toLong())
                    }
                }
            }
            2 -> {
                if (stats.largest.isEmpty()) EmptySpending()
                stats.largest.take(5).forEach { bill ->
                    StatEntry(bill, names, stats.total.expense, onOpen)
                }
                if (stats.largest.size > 5) {
                    TextButton(onClick = { onDetails(BillSlice.LARGEST, 0) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("查看全部 ${stats.largest.size} 笔支出")
                    }
                }
            }
        }
    }
}

internal fun weekdayName(day: Int) = "周" + "一二三四五六日"[day - 1]

@Composable
private fun EmptySpending() {
    Text("这段时间没有支出", Modifier.padding(vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
