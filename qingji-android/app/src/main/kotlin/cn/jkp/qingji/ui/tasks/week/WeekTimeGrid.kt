package cn.jkp.qingji.ui.tasks.week

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import cn.jkp.qingji.domain.task.DragPart
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.domain.task.WeekColumn
import cn.jkp.qingji.domain.task.WeekEntry
import cn.jkp.qingji.domain.task.weekColumns
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import cn.jkp.qingji.ui.theme.smallMetadata

internal fun clock(minute: Int) = (minute / 60).toString().padStart(2, '0') + ":" +
    (minute % 60).toString().padStart(2, '0')

@Composable
internal fun ScheduleTitle(
    entry: WeekEntry,
    modifier: Modifier = Modifier,
    text: String = entry.title,
    style: TextStyle = MaterialTheme.typography.labelSmall,
    maxLines: Int = 1,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (entry.done) QingjiIcon(ActionIcon.Check, "已完成", size = 14.dp)
        Text(text, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

internal val WeekEntry.description get() = listOfNotNull(typeName, if (tentative) "待定" else null, if (conflict) "时间冲突" else null).joinToString(" · ")
internal val WeekEntry.timeText get() = when {
    day == null -> label
    minute == null -> "全天 $label".trim()
    endMinute == null -> "$label ${clock(minute)}".trim()
    else -> "${clock(minute)}–${clock(endMinute)}"
}

@Composable
internal fun WeekTimeGrid(
    days: List<LocalDate>, today: LocalDate, zone: ZoneId, entries: Map<LocalDate?, List<WeekEntry>>,
    jump: Int, compactSummary: (@Composable () -> Unit)?,
    onView: (WeekEntry) -> Unit, onGroup: (List<WeekEntry>) -> Unit, onEdit: OpenSchedule,
) {
    val density = LocalDensity.current
    val scroll = rememberScrollState(with(density) { 480.dp.roundToPx() })
    val current = days.indexOf(today)
    val colors = MaterialTheme.colorScheme
    val now by produceState(-1, current, zone) {
        if (current < 0) {
            value = -1
            return@produceState
        }
        while (true) {
            val millis = SystemTimeProvider.nowMillis()
            value = Instant.ofEpochMilli(millis).atZone(zone).toLocalTime().toSecondOfDay() / 60
            delay(60000L - millis % 60000L)
        }
    }
    var lastJump by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(jump) {
        if (jump != lastJump && jump > 0 && current >= 0) {
            val minute = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(zone).toLocalTime().toSecondOfDay() / 60
            lastJump = jump
            scroll.scrollTo((with(density) { minute.dp.roundToPx() } - scroll.viewportSize / 2).coerceAtLeast(0))
        }
    }
    var drag by remember { mutableStateOf<DragPreview?>(null) }
    val latestOpen by rememberUpdatedState(onEdit)
    val open: OpenSchedule = { id, draft -> latestOpen(id, draft) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).testTag("weekGrid")) {
            compactSummary?.invoke()
            Box(Modifier.fillMaxWidth().padding(top = 10.dp).height(1460.dp)) {
                Canvas(Modifier.matchParentSize().padding(start = axisWidth)) {
                    val width = size.width / days.size
                    for (hour in 0..24) {
                        val y = (hour * 60).dp.toPx()
                        drawLine(colors.outline.copy(alpha = .2f), Offset(0f, y), Offset(size.width, y))
                    }
                    for (index in days.indices) {
                        val x = index * width
                        drawLine(colors.outline.copy(alpha = .13f), Offset(x, 0f), Offset(x, 1440.dp.toPx()))
                    }
                }
                for (hour in 0..24) {
                    if (current >= 0 && now >= 0 && kotlin.math.abs(hour * 60 - now) < 16) continue
                    Text(clock(hour * 60), Modifier.offset(y = (hour * 60 - 7).dp).padding(start = 3.dp),
                        style = MaterialTheme.typography.smallMetadata, color = colors.onSurfaceVariant, maxLines = 1)
                }
                Row(Modifier.matchParentSize().padding(start = axisWidth)) {
                    days.forEachIndexed { index, day ->
                        DayBlocks(entries[day].orEmpty(), Modifier.weight(1f).fillMaxHeight()
                            .background(if (day == today) colors.tertiary.copy(alpha = .045f) else Color.Transparent)
                            .testTag("day-$day").createOnHold(day, open),
                            index, days.size, drag, { drag = it }, onView, onGroup, open)
                    }
                }
                if (current >= 0 && now >= 0) {
                    val nowBadge = QingjiDesign.colors.nowBadge
                    val nowLine = QingjiDesign.colors.nowLine
                    Text(clock(now), Modifier.offset { IntOffset(0, (now - 8).dp.roundToPx()) }.background(nowBadge.container, RoundedCornerShape(6.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .clearAndSetSemantics { contentDescription = "当前时间 ${clock(now)}" },
                        color = nowBadge.content, style = MaterialTheme.typography.labelSmall)
                    Canvas(Modifier.matchParentSize().padding(start = axisWidth)) {
                        val x = current * size.width / days.size
                        val y = now.dp.toPx()
                        drawLine(nowLine.copy(alpha = .5f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                        drawLine(nowLine, Offset(x, y), Offset(x + size.width / days.size, y), 2.dp.toPx())
                        drawCircle(nowLine, 3.dp.toPx(), Offset(x, y))
                    }
                }
            }
        }
        drag?.let {
            Text(it.label, Modifier.align(Alignment.TopCenter).padding(4.dp)
                .background(colors.primary, RoundedCornerShape(12.dp)).padding(8.dp),
                color = colors.onPrimary, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun DayBlocks(
    entries: List<WeekEntry>, modifier: Modifier, index: Int, count: Int, drag: DragPreview?,
    preview: (DragPreview?) -> Unit, onView: (WeekEntry) -> Unit, onGroup: (List<WeekEntry>) -> Unit, onEdit: OpenSchedule,
) {
    var columnWidth by remember { mutableIntStateOf(0) }
    val minWidth = with(LocalDensity.current) { 68.dp.roundToPx() }
    val columns = remember(entries, columnWidth, minWidth, count) {
        gridBlocks(weekColumns(entries), if (count == 1) Int.MAX_VALUE else (columnWidth / minWidth).coerceAtLeast(1))
    }
    val colors = MaterialTheme.colorScheme
    Layout(modifier = modifier.onSizeChanged { columnWidth = it.width }, content = {
        for (block in columns) {
            val entry = block.column.entry
            val group = block.group
            if (group != null) {
                val conflict = group.any { it.conflict }
                Box(Modifier.padding(horizontal = 2.dp).fillMaxSize()
                    .background(colors.tertiary.copy(alpha = .13f), RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = "查看重叠待办") { onGroup(group) }
                    .semantics {
                        contentDescription = group.joinToString("；") { "${it.day} ${it.timeText} ${it.title} ${it.description}" }
                    }.padding(horizontal = 5.dp, vertical = 2.dp), contentAlignment = Alignment.TopStart) {
                    Text("${group.size} 项重叠", style = MaterialTheme.typography.labelLarge,
                        color = if (conflict) colors.error else colors.onSurface)
                }
                continue
            }
            val tint = entry.tint()
            val active = drag?.takeIf { it.entry == entry && !entry.repeating && it.draft != entry.interval }
            val marker = when (entry.label) {
                "开始" -> "始·"
                "截止" -> "止·"
                else -> ""
            }
            Box(Modifier.padding(horizontal = 1.dp)
                .editOnDrag(entry, index, count, columnWidth, preview, onEdit)
                .clickable(onClickLabel = "查看待办详情") { onView(entry) }
                .layout { measurable, constraints ->
                    // 预览只移动内部内容，保持手势坐标系不动。调整高度时文字不跟着拉伸。
                    val dx = (active?.shift ?: 0) * columnWidth
                    val dy = (((active?.minutes ?: 0f) / 15).roundToInt() * 15).dp.roundToPx()
                    val resize = when (active?.part) {
                        DragPart.START -> -dy
                        DragPart.END -> dy
                        else -> 0
                    }
                    val height = (constraints.maxHeight + resize).coerceAtLeast(1)
                    val block = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        block.placeRelative(dx, if (active?.part == DragPart.END) 0 else dy)
                    }
                }
                .scheduleStyle(entry, grid = true)
                .semantics { contentDescription = "${entry.day} ${entry.timeText} ${entry.title} ${entry.description}" }) {
                Spacer(Modifier.width(3.dp).fillMaxHeight().background(tint, RoundedCornerShape(2.dp)))
                if (entry.conflict) {
                    Spacer(Modifier.align(Alignment.TopEnd).padding(2.dp).size(5.dp)
                        .background(colors.error, androidx.compose.foundation.shape.CircleShape))
                }
                ScheduleTitle(
                    entry, Modifier.padding(start = 6.dp, top = 1.dp, end = 3.dp),
                    text = marker + entry.title + if (count == 1) "  " + entry.timeText + "  " + entry.description else "",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 17.sp,
                        textDecoration = if (entry.done) TextDecoration.LineThrough else null,
                        color = if (entry.done) colors.onSurfaceVariant else colors.onSurface,
                    ),
                    maxLines = Int.MAX_VALUE,
                )
            }
        }
    }) { measurables, constraints ->
        val width = constraints.maxWidth
        val blocks = measurables.mapIndexed { index, measurable ->
            val (entry, lane, count) = columns[index].column
            val left = width * lane / count
            val right = width * (lane + 1) / count
            val start = requireNotNull(entry.minute)
            val top = start.dp.roundToPx()
            val bottom = columns[index].end.dp.roundToPx()
            val placeable = measurable.measure(Constraints.fixed(right - left, bottom - top))
            Triple(placeable, left, top)
        }
        layout(width, constraints.maxHeight) {
            blocks.forEach { (block, x, y) -> block.placeRelative(x, y) }
        }
    }
}

private fun WeekEntry.displayEnd() = endMinute ?: (requireNotNull(minute) + 20)
private data class GridBlock(val column: WeekColumn, val end: Int, val group: List<WeekEntry>? = null)

// 相交区间链在同一组内。只折叠宽度不足的组，首尾相接的下一项仍能单独拖动。
private fun gridBlocks(columns: List<WeekColumn>, lanes: Int): List<GridBlock> = buildList {
    var index = 0
    while (index < columns.size) {
        val column = columns[index]
        var end = column.entry.displayEnd()
        if (column.count <= lanes) {
            add(GridBlock(column, end))
            index++
        } else {
            val first = index++
            while (index < columns.size && requireNotNull(columns[index].entry.minute) < end) {
                end = maxOf(end, columns[index++].entry.displayEnd())
            }
            add(GridBlock(WeekColumn(column.entry, 0, 1), end, columns.subList(first, index).map { it.entry }))
        }
    }
}
