package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.task.TaskWeek
import cn.jkp.qingji.ui.theme.metadata
import java.time.LocalDate

internal fun LocalDate.weekday() = "一二三四五六日"[dayOfWeek.value - 1]

@Composable
internal fun WeekDates(
    days: List<LocalDate>, today: LocalDate, selected: LocalDate, week: TaskWeek?,
    onSelect: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        days.forEach { day ->
            val active = day == selected
            val count = week?.days?.get(day).orEmpty().size
            Column(
                Modifier.weight(1f).selectable(active, role = Role.Tab) { onSelect(day) }
                    .semantics { contentDescription = "查看${day}待办" }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(day.weekday().toString(), style = MaterialTheme.typography.metadata, color = colors.onSurfaceVariant)
                val marker = when {
                    active -> Modifier.background(colors.primary, CircleShape)
                    day == today -> Modifier.border(1.5.dp, colors.tertiary, CircleShape)
                    else -> Modifier
                }
                CalendarDayNumber(day.dayOfMonth, day == today,
                    if (active) colors.onPrimary else colors.onSurface, marker, 32.dp)
                LunarLabel(day)
                Row(Modifier.height(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(count.coerceAtMost(3)) { Spacer(Modifier.size(4.dp).background(colors.tertiary, CircleShape)) }
                }
            }
        }
    }
}

@Composable
internal fun WeekStats(week: TaskWeek, current: Boolean, onFloating: () -> Unit) {
    val stats = week.summary
    val floating = week.days[null].orEmpty().size
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text((if (current) "本周" else "该周") + " ${stats.total} 项 · 完成 ${stats.completed} · 计划 ${durationText(stats.minutes)}",
            Modifier.weight(1f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.metadata)
        if (floating > 0) TextButton(onFloating, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text("未安排 · $floating", style = MaterialTheme.typography.metadata)
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
internal fun WeekLayoutToggle(title: String, grid: Boolean, onGrid: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        WeekSwitch(grid, onGrid)
    }
}

@Composable
internal fun WeekSwitch(grid: Boolean, onGrid: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(contentAlignment = Alignment.Center) {
        Spacer(Modifier.matchParentSize().padding(vertical = 5.dp)
            .background(colors.outlineVariant, RoundedCornerShape(12.dp)))
        Row(Modifier.selectableGroup().padding(horizontal = 3.dp)) {
            listOf("日程", "时间表").forEachIndexed { i, label ->
                val active = grid == (i == 1)
                Box(Modifier.widthIn(min = 60.dp).heightIn(min = 48.dp)
                    .selectable(active, role = Role.Tab) { onGrid(i == 1) }
                    .padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(label, Modifier.then(if (active) Modifier.background(colors.surface, RoundedCornerShape(9.dp)) else Modifier)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                        color = if (active) colors.onSurface else colors.onSurfaceVariant,
                        style = if (active) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
internal fun GridDates(
    days: List<LocalDate>, today: LocalDate, week: TaskWeek,
    onList: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val hasAllDay = days.any { day -> week.days[day].orEmpty().any { it.minute == null } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(axisWidth), contentAlignment = Alignment.Center) {
            if (hasAllDay) Text("全天", style = MaterialTheme.typography.metadata)
        }
        days.forEach { day ->
            val allDay = week.days[day].orEmpty().filter { it.minute == null }
            Column(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable { onList(day) }
                    .semantics { contentDescription = "打开${day}清单" },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text("周${day.weekday()}  ${day.dayOfMonth}", style = MaterialTheme.typography.labelMedium,
                    color = if (day == today) colors.tertiary else colors.onSurface)
                if (days.size == 1 && LocalLunarLabels.current) {
                    cn.jkp.qingji.domain.calendar.LunarCalendar.from(day)?.let {
                        Text("农历 ${it.label}" + it.festival?.let { name -> " · $name" }.orEmpty(),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
                if (hasAllDay) {
                    val first = allDay.firstOrNull()
                    if (first == null) Spacer(Modifier.height(24.dp)) else {
                        ScheduleTitle(first, Modifier.padding(2.dp).scheduleStyle(first).padding(horizontal = 5.dp, vertical = 2.dp),
                            text = if (allDay.size == 1) first.title else "全天 ${allDay.size} 项")
                    }
                }
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}
