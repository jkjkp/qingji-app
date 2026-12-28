package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.rememberTextMeasurer
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.ui.components.ChevronDirection
import cn.jkp.qingji.ui.components.QingjiChevron
import java.time.LocalDate

internal fun metricLabel(metric: TrendMetric) = when (metric) {
    TrendMetric.EXPENSE -> "支出"
    TrendMetric.INCOME -> "收入"
    TrendMetric.COMPARE -> "收支对比"
    TrendMetric.NET -> "结余"
}

internal fun grainLabel(grain: TrendGrain) = when (grain) {
    TrendGrain.DAY -> "按天"
    TrendGrain.WEEK -> "按周"
    TrendGrain.MONTH -> "按月"
}

internal fun rangeLabel(range: TrendRange) = when (range) {
    TrendRange.WEEK -> "近 7 天"
    TrendRange.MONTH -> "近 30 天"
    TrendRange.QUARTER -> "近 90 天"
    TrendRange.YEAR -> "近一年"
    TrendRange.THIS_MONTH -> "本月"
    TrendRange.LAST_MONTH -> "上月"
    TrendRange.THIS_YEAR -> "今年"
    TrendRange.CUSTOM -> "自定义范围"
}

internal fun LocalDate.shortDate() = "$monthValue/$dayOfMonth"

internal fun StatsPeriod.dateLabel(): String = when {
    start == end -> "${start.year}/${start.shortDate()}"
    start.year != end.year -> "${start.year}/${start.shortDate()} – ${end.year}/${end.shortDate()} · 跨年"
    else -> "${start.year}/${start.shortDate()} – ${end.shortDate()}" +
        if (start.month != end.month) " · 跨月" else ""
}

@Composable
internal fun PeriodDates(period: StatsPeriod) {
    val style = MaterialTheme.typography.bodyMedium
    val measurer = rememberTextMeasurer()
    val date = period.dateLabel()
    val compact = date.replace(" – ", "–").replace(" · ", " ")
    BoxWithConstraints(Modifier.testTag("trendScope")) {
        val label = when {
            measurer.measure(date, style).size.width <= constraints.maxWidth -> date
            measurer.measure(compact, style).size.width <= constraints.maxWidth -> compact
            else -> date.replace(" – ", " –\n")
        }
        Text(label, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun PeriodRow(period: StatsPeriod, range: TrendRange, onRange: (TrendRange) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().testTag("trendControls"),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        PickerPill(range, TrendRange.entries, ::rangeLabel, "统计范围", "trend-range", onRange)
        Box(Modifier.padding(vertical = 4.dp)) { PeriodDates(period) }
    }
}

@Composable
internal fun StatTabs(
    options: List<String>, selected: Int, tagPrefix: String, underline: Boolean = false, onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val base = if (underline) Color.Transparent else colors.onSurface.copy(alpha = .055f)
    val shape = RoundedCornerShape(12.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(shape).background(base).selectableGroup()) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelLarge
        val padding = with(LocalDensity.current) { 12.dp.toPx() }
        val widths = options.map { measurer.measure(it, style).size.width + padding }
        val extra = (constraints.maxWidth - widths.sum()) / options.size
        val wide = extra >= 0
        val compactLabels = !wide && underline
        val columns = when {
            wide || compactLabels -> options.size
            options.size == 4 && widths.max() * 2 <= constraints.maxWidth -> 2
            else -> 1
        }
        Column {
            options.indices.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    group.forEach { index ->
                        val text = options[index]
                        val active = index == selected
                        val weight = if (wide) widths[index] + extra else 1f
                        val display = if (compactLabels) text.take(2) else text
                        Box(
                            Modifier.weight(weight).heightIn(min = 48.dp).testTag("$tagPrefix-$text")
                                .semantics { if (compactLabels) contentDescription = text }
                                .selectable(active, role = Role.Tab) { onSelect(index) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (active && !underline) Box(Modifier.matchParentSize().padding(3.dp)
                                .background(colors.surface, RoundedCornerShape(10.dp)))
                            Text(display, Modifier.padding(vertical = 7.dp),
                                color = if (active && underline) colors.tertiary else if (active) colors.primary else colors.onSurfaceVariant,
                                style = if (active) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium)
                            if (active && underline) Box(Modifier.align(Alignment.BottomCenter)
                                .size(32.dp, 3.dp).background(colors.tertiary, shape))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun <T> PickerPill(
    value: T, options: List<T>, label: (T) -> String, description: String, tag: String, onPick: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            modifier = Modifier.heightIn(min = 48.dp).testTag(tag)
                .semantics { contentDescription = "$description ${label(value)}" },
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label(value), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(4.dp))
                QingjiChevron(Modifier.size(16.dp), direction = ChevronDirection.Down)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option), color = if (value == option) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface) },
                    onClick = { expanded = false; onPick(option) },
                    modifier = Modifier.testTag("$tag-${label(option)}"),
                )
            }
        }
    }
}
