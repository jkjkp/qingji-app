package cn.jkp.qingji.ui.mine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.data.activity.ActivityAction
import cn.jkp.qingji.data.activity.DayActivity
import cn.jkp.qingji.data.activity.DayCounts
import cn.jkp.qingji.data.activity.DayItem
import cn.jkp.qingji.domain.activity.ActivityKind
import cn.jkp.qingji.domain.activity.heatScopeKinds
import cn.jkp.qingji.domain.activity.heatmapRange
import cn.jkp.qingji.domain.ledger.displayMoney
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.components.DateStepButton
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiAmount
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.navigation.RecordTarget
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor
import cn.jkp.qingji.ui.theme.metadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.absoluteValue

private val dayTitleFormat = DateTimeFormatter.ofPattern("M月d日")
private val weekdayFormat = DateTimeFormatter.ofPattern("E", Locale.CHINA)
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun DayActivityScreen(
    day: LocalDate,
    onDayChange: (LocalDate) -> Unit,
    onClose: () -> Unit,
    detail: @Composable (RecordTarget, () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) = key(day) {
    val container = requireAppContainer()
    val zone = remember { ZoneId.systemDefault() }
    val range = remember {
        heatmapRange(Instant.ofEpochMilli(container.timeProvider.nowMillis()).atZone(zone).toLocalDate())
    }
    val listState = rememberLazyListState()
    var selectedKind by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableLongStateOf(0L) }
    var data by remember { mutableStateOf<DayActivity?>(null) }
    var scope by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(container, retry) {
        failed = false
        try {
            container.heatScopeStore.scope.distinctUntilChanged().collectLatest { selected ->
                scope = selected
                data = null
                container.activity.observeDay(day, heatScopeKinds(selected)).collect { data = it }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            failed = true
        }
    }
    val target = when (selectedKind) {
        ActivityKind.TASK -> RecordTarget.Task(selectedId)
        ActivityKind.LEDGER -> RecordTarget.Ledger(selectedId)
        ActivityKind.IDEA -> RecordTarget.Idea(selectedId)
        else -> null
    }
    Column(modifier) {
        if (target != null) {
            BackHandler { selectedKind = null }
            detail(target) { selectedKind = null }
            return@Column
        }
        QingjiTopBar(
            title = day.format(dayTitleFormat),
            navigation = { QingjiBackButton(onClose) },
            actions = {
                DateStepButton("前一天", previous = true, enabled = day > range.start) {
                    onDayChange(day.minusDays(1))
                }
                DateStepButton("后一天", previous = false, enabled = day < range.end) {
                    onDayChange(day.plusDays(1))
                }
            },
        )
        val loaded = data
        val empty = !failed && loaded != null && loaded.items.isEmpty()
        LazyColumn(
            Modifier.fillMaxSize().testTag("dayActivity"),
            state = listState,
            verticalArrangement = if (empty) Arrangement.spacedBy(0.dp, BiasAlignment.Vertical(-0.25f))
                else Arrangement.Top,
            contentPadding = PaddingValues(start = QingjiSpacing.PageHorizontal, end = QingjiSpacing.PageHorizontal,
                top = QingjiSpacing.GapSm, bottom = QingjiSpacing.ListBottom),
        ) {
            when {
                failed -> item { TextButton(onClick = { retry++ }) { Text("未能加载当天操作，点此重试") } }
                // 保留顶栏和切日操作，首个查询结果返回前不绘制进度条或空态。
                loaded == null -> Unit
                empty -> item(key = "empty") {
                    DayActivityEmpty(scope, showToday = day < range.end) { onDayChange(range.end) }
                }
                else -> {
                    item(key = "summary") { DaySummary(day, loaded.counts) }
                    itemsIndexed(loaded.items, key = { _, row -> row.event.id }) { index, row ->
                        TimelineRow(row, zone, index == 0, index == loaded.items.lastIndex) {
                            selectedId = row.event.entityId
                            selectedKind = row.event.kind
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DaySummary(day: LocalDate, counts: DayCounts) {
    Column(verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapXs)) {
        Text("${day.format(weekdayFormat)}  ·  ${counts.total} 次操作", style = MaterialTheme.typography.titleMedium)
        val breakdown = listOf("待办" to counts.tasks, "账目" to counts.ledger, "想法" to counts.ideas)
            .filter { it.second > 0 }.joinToString("   ·   ") { "${it.first} ${it.second}" }
        Text(breakdown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.padding(top = QingjiSpacing.GapMd, bottom = QingjiSpacing.GapXs))
    }
}

@Composable
private fun TimelineRow(row: DayItem, zone: ZoneId, first: Boolean, last: Boolean, onOpen: () -> Unit) {
    val event = row.event
    val content = row.content
    val colors = MaterialTheme.colorScheme
    val muted = colors.onSurfaceVariant
    val type = MaterialTheme.typography
    val (kind, accent) = when (event.kind) {
        ActivityKind.TASK -> "待办" to incomeColor()
        ActivityKind.LEDGER -> "账目" to expenseColor()
        else -> "想法" to colors.tertiary
    }
    val action = when (event.action) {
        ActivityAction.CREATE -> "新增"
        ActivityAction.UPDATE -> "修改"
        else -> "删除"
    }
    val annotation = when {
        content == null -> ""
        event.snapshot == null -> if (row.canOpen) " · 当前内容" else " · 最后内容"
        !row.canOpen && event.action != ActivityAction.DELETE -> " · 已删除"
        else -> ""
    }
    val click = if (row.canOpen) Modifier.clickable(onClickLabel = "查看当前$kind", onClick = onOpen) else Modifier
    Row(Modifier.fillMaxWidth().then(click).heightIn(min = 48.dp)) {
        Text(timeFormat.format(Instant.ofEpochMilli(event.occurredTime).atZone(zone)),
            Modifier.padding(top = QingjiSpacing.CompactRowVertical).widthIn(min = 40.dp),
            style = type.metadata, color = muted)
        Column(
            Modifier.weight(1f).drawBehind {
                val dot = Offset(12.dp.toPx(), 12.dp.toPx() + 8.sp.toPx())
                val line = muted.copy(alpha = .22f)
                val gap = 7.dp.toPx()
                if (!first) drawLine(line, Offset(dot.x, 0f), dot.copy(y = dot.y - gap), 1.dp.toPx())
                if (!last) drawLine(line, dot.copy(y = dot.y + gap), Offset(dot.x, size.height), 1.dp.toPx())
                drawCircle(if (row.canOpen) accent else muted, 4.dp.toPx(), dot)
            }.padding(start = 28.dp, top = QingjiSpacing.CompactRowVertical, bottom = QingjiSpacing.CompactRowVertical),
            verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapXs),
        ) {
            Text("$action$kind$annotation", style = type.metadata, color = if (row.canOpen) accent else muted)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(content?.title ?: "原记录不可用", Modifier.padding(end = QingjiSpacing.GapSm),
                    style = type.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = if (row.canOpen) colors.onSurface else muted)
                content?.amountFen?.let { amount ->
                    QingjiAmount(
                        (if (amount < 0) "−¥" else "+¥") + displayMoney(amount.absoluteValue),
                        type.titleMedium,
                        if (!row.canOpen) muted else if (amount < 0) expenseColor() else incomeColor(),
                    )
                }
            }
            if (content != null) {
                if (content.detail.isNotBlank()) Text(content.detail, style = type.bodyMedium, color = muted)
                if (content.labels.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapXs),
                        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapXs)) {
                        content.labels.forEach { QingjiChip(it, qingjiChipColors(it)) }
                    }
                }
                content.changes.forEach { Text(it, style = type.bodyMedium, color = muted) }
            }
        }
    }
}
