package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.components.deletion.Item
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.data.ledger.LedgerTotals
import cn.jkp.qingji.ui.theme.QingjiSpacing
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** 账单列表：月份切换、按天分节、月结摘要与新增按钮。 */
@Composable
internal fun LedgerEntryListPane(
    selection: Selection,
    month: YearMonth,
    totals: LedgerTotals,
    entries: List<LedgerEntryEntity>?,
    daySections: List<Pair<LocalDate, List<LedgerEntryEntity>>>,
    categoryNames: Map<Long, String>,
    zone: ZoneId,
    listState: LazyListState,
    currentMonth: YearMonth,
    onMonthChange: (YearMonth) -> Unit,
    onOpenEntry: (LedgerEntryEntity) -> Unit,
    onNewEntry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        Column(Modifier.fillMaxSize()) {
            if (!selection.active) LedgerMonthStrip(
                month = month, count = totals.count,
                currentMonth = currentMonth, onMonthChange = onMonthChange,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = QingjiSpacing.PageHorizontal, top = QingjiSpacing.GapXs, end = QingjiSpacing.PageHorizontal, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { LedgerMonthSummary(totals) }
                when {
                    entries == null -> item { Text("正在加载账目…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    entries.isEmpty() -> item { LedgerEmpty() }
                    else -> {
                        // The query is already ordered by occurred time, so daySections keeps that order.
                        daySections.forEach { (day, dayEntries) ->
                            item(key = "day-$day") {
                                // The month is already on the strip above; repeating it here is what
                                // used to contradict the heading.
                                LedgerSectionHead("${day.dayOfMonth} 日 · ${weekdayLabel(day.dayOfWeek)}")
                            }
                            items(dayEntries, key = { it.id }) { entry ->
                                selection.Item(entry.id, open = { onOpenEntry(entry) }) {
                                    LedgerRow(entry, categoryNames[entry.categoryId] ?: "类别不可用", zone, selected = it)
                                }
                            }
                        }
                        item { LedgerMonthFooter(month, totals) }
                    }
                }
            }
        }
        if (!selection.active) FloatingActionButton(
            onClick = onNewEntry,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).size(52.dp)
                .semantics { contentDescription = "新增账目" },
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) { QingjiIcon(ActionIcon.Add) }
    }
}
