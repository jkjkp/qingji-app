package cn.jkp.qingji.ui.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.*
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.ui.components.QingjiDateRangeDialog
import cn.jkp.qingji.ui.theme.*
import kotlinx.coroutines.flow.catch
import java.time.LocalDate

@Composable
internal fun LedgerStatsScreen(
    repo: LedgerRepository,
    categoryNames: Map<Long, String>,
    onOpenDay: (LocalDate) -> Unit,
    onOpenEntry: (LedgerEntryEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val calendar = rememberLedgerCalendar()
    var range by rememberSaveable { mutableStateOf(TrendRange.MONTH) }
    var first by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var last by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var metric by rememberSaveable { mutableStateOf(TrendMetric.EXPENSE) }
    var granularity by rememberSaveable { mutableStateOf(TrendGrain.DAY) }
    var index by rememberSaveable { mutableIntStateOf(-1) }
    var slice by rememberSaveable { mutableStateOf<BillSlice?>(null) }
    var sliceId by rememberSaveable { mutableLongStateOf(0L) }
    val custom = first?.let { StatsPeriod(it, requireNotNull(last)) }
    val period = range.period(calendar.today, custom)
    val grains = range.grains(period.days)
    val grain = grains.coerce(granularity)
    // 明细替换列表时保留分析标签与分类展开状态。
    val analysis = rememberSaveableStateHolder()
    val scroll = rememberLazyListState()
    val detailsScroll = rememberLazyListState()
    var failure by remember(period, calendar.zone) { mutableStateOf(false) }

    fun selectRange(next: TrendRange, dates: StatsPeriod? = custom) {
        range = next
        granularity = next.grains(next.period(calendar.today, dates).days)
            .coerce(grain)
        index = -1
        scroll.requestScrollToItem(0)
    }
    if (picking) QingjiDateRangeDialog(
        initialStart = first, initialEnd = last,
        onDismiss = { picking = false },
        onConfirm = { start, end ->
            first = start
            last = end
            selectRange(TrendRange.CUSTOM, StatsPeriod(start, end))
            picking = false
        },
    )
    BackHandler(slice != null) { slice = null }
    val stats = key(repo, period, calendar.zone, grains) {
        remember { repo.observeStatistics(period, calendar.zone, grains).catch { failure = true } }
            .collectAsState(initial = null).value
    }
    val series = stats?.series?.getValue(grain)
    val selected = series?.let { if (index in it.buckets.indices) index else it.peakIndex(metric) } ?: 0
    val active = slice
    val page = modifier.fillMaxWidth().wrapContentWidth().widthIn(max = 720.dp).fillMaxWidth()
    when {
        failure -> Text("统计读取失败，请返回重试", page.padding(16.dp), color = MaterialTheme.colorScheme.error)
        active != null && stats != null && series != null -> StatDetails(
            stats, active, sliceId, series.buckets[selected], metric, categoryNames, detailsScroll, onOpenEntry, page,
        )
        stats == null || series == null -> Box(page, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> LazyColumn(
            modifier = page.testTag("statsList"),
            state = scroll,
            contentPadding = PaddingValues(horizontal = QingjiSpacing.PageHorizontal, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapMd),
        ) {
            item {
                PeriodRow(period, range) {
                    if (it == TrendRange.CUSTOM) picking = true else selectRange(it)
                }
            }
            item { StatsOverview(stats) }
            item {
                LedgerTrendCard(
                    series, metric, grains, selected,
                    onMetric = { metric = it; index = -1 },
                    onGrain = { granularity = it; index = -1 },
                    onSelect = { index = it },
                    onOpen = {
                        if (grain == TrendGrain.DAY) onOpenDay(it.start)
                        else {
                            detailsScroll.requestScrollToItem(0)
                            // 修改最高一笔后，明细仍然停留在刚才选中的时段。
                            index = selected
                            slice = BillSlice.PERIOD
                        }
                    },
                )
            }
            item {
                analysis.SaveableStateProvider("analysis") {
                    LedgerAnalysis(stats, categoryNames, onOpenEntry) { type, id ->
                        detailsScroll.requestScrollToItem(0)
                        sliceId = id
                        slice = type
                    }
                }
            }
            item { Spacer(Modifier.height(QingjiSpacing.ListBottom)) }
        }
    }
}

@Composable
internal fun StatsCard(tag: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(QingjiRadius.Md),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(QingjiSpacing.CardPadding), verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content)
    }
}

@Composable
internal fun balanceColor(value: Long): Color = when {
    value > 0 -> incomeColor()
    value < 0 -> expenseColor()
    else -> MaterialTheme.colorScheme.onSurface
}

@Composable
private fun StatsOverview(stats: LedgerStatistics) {
    val totals = stats.total
    val label = MaterialTheme.typography.bodyMedium
    val amount = MaterialTheme.typography.barTitle
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val values = listOf(
        Triple("支出", "¥${money(totals.expense)}", expenseColor()),
        Triple("收入", "¥${money(totals.income)}", incomeColor()),
        Triple("结余", balanceText(totals.net), balanceColor(totals.net)),
    )
    val measurer = rememberTextMeasurer()
    StatsCard("statsOverview") {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val widths = values.map { measurer.measure(it.second, amount).size.width }
            if (widths.sum() + with(LocalDensity.current) { 20.dp.roundToPx() } <= constraints.maxWidth) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    values.forEach { (title, text, color) ->
                        Column {
                            Text(title, style = label, color = muted)
                            Text(text, style = amount, color = color)
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    values.forEach { (title, text, color) ->
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            itemVerticalAlignment = Alignment.CenterVertically) {
                            Text(title, style = label, color = muted)
                            Text(text, style = amount, color = color)
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("日均支出 ¥${money(stats.dailyAverage)}", style = label)
            stats.peakDay?.let { (date, value) ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("支出最高 ${date.shortDate()}", style = label)
                    Text("¥${money(value)}", style = label)
                }
            }
        }
        Text(stats.change, style = label, color = muted)
    }
}
