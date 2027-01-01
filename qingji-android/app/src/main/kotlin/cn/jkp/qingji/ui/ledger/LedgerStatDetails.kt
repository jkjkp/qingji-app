package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.balanceText
import cn.jkp.qingji.ui.components.balanceColor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.ui.components.QingjiAmount
import cn.jkp.qingji.ui.theme.QingjiSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun StatDetails(
    stats: LedgerStatistics, slice: BillSlice, id: Long, bucket: TrendBucket, metric: TrendMetric,
    names: Map<Long, String>, scroll: LazyListState, onOpen: (LedgerEntryEntity) -> Unit, modifier: Modifier,
) {
    val title = when (slice) {
        BillSlice.LARGEST -> "全部支出 · 按金额排序"
        BillSlice.WEEKDAY -> weekdayName(id.toInt()) + "支出"
        BillSlice.CATEGORY -> "${names[id].orEmpty()} · 支出"
        BillSlice.AFTER_REFUNDS -> "${names[id].orEmpty()} · 支出与退款"
        BillSlice.PERIOD -> metricLabel(metric) + "明细"
    }
    val period = if (slice == BillSlice.PERIOD) StatsPeriod(bucket.start, bucket.end) else stats.period
    val rows by produceState<List<DatedBill>?>(null, stats, slice, id, bucket, metric) {
        value = withContext(Dispatchers.Default) { stats.details(slice, id, bucket, metric) }
    }
    val bills = rows ?: return
    LazyColumn(modifier.testTag("statDetails"), state = scroll,
        contentPadding = PaddingValues(QingjiSpacing.PageHorizontal),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(title, style = MaterialTheme.typography.titleMedium)
            PeriodDates(period)
        }
        if (bills.isEmpty()) item { Text("这段时间没有相关账目") }
        items(bills, key = { it.entry.id }) { bill ->
            StatEntry(bill, names, stats.total.expense.takeIf { slice == BillSlice.LARGEST }, onOpen)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
internal fun StatEntry(
    bill: DatedBill, names: Map<Long, String>, total: Long?, onOpen: (LedgerEntryEntity) -> Unit,
) {
    val entry = bill.entry
    val amount = if (bill.expense) -entry.amountFen else entry.amountFen
    val label = names[entry.categoryId] ?: "未分类"
    val text = if (entry.isRefund) "$label · 退款" else label
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("statEntry-${entry.id}")
        .clickable(onClickLabel = "打开账目") { onOpen(entry) }.padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(entry.title ?: text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            QingjiAmount(balanceText(amount), MaterialTheme.typography.titleSmall, balanceColor(amount))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(listOfNotNull("${bill.date.year}/${bill.date.shortDate()}", text.takeIf { entry.title != null }, entry.note)
                .joinToString(" · "),
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (total != null) Text(percentage(entry.amountFen, total),
                style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
}
