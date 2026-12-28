package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import cn.jkp.qingji.R
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.repeatDescription
import cn.jkp.qingji.domain.task.WeekEntry
import cn.jkp.qingji.ui.tasks.TaskPreviewSheet
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.ui.theme.metadata

/** 同一份日程用于周视图、未安排和重叠时段。按日历查询的全天、开始时间顺序展示。 */
@Composable
internal fun AgendaList(
    entries: List<WeekEntry>,
    state: LazyListState = rememberLazyListState(),
    daySheet: Boolean = false,
    emptyText: String = "这一天暂无安排",
    onView: (WeekEntry) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyText, color = colors.onSurfaceVariant)
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        state = state,
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        items(entries.size) { index ->
            val entry = entries[index]
            val edge = 16.dp
            val shape = when {
                entries.size == 1 -> RoundedCornerShape(edge)
                index == 0 -> RoundedCornerShape(topStart = edge, topEnd = edge)
                index == entries.lastIndex -> RoundedCornerShape(bottomStart = edge, bottomEnd = edge)
                else -> RoundedCornerShape(0.dp)
            }
            Surface(shape = shape, color = colors.surface) {
                Column {
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
                    AgendaRow(entry, daySheet) { onView(entry) }
                }
            }
        }
    }
}

@Composable
private fun AgendaRow(entry: WeekEntry, daySheet: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = entry.tint()
    val secondary = colors.onSurfaceVariant
    val padding = if (daySheet) PaddingValues(start = 4.dp, top = 8.dp, bottom = 8.dp) else PaddingValues(14.dp)
    val typography = MaterialTheme.typography
    val titleStyle = if (daySheet) typography.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium)
        else typography.titleMedium
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "查看待办详情", onClick = onClick)
            .heightIn(min = 64.dp).padding(padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (entry.day != null) Column(
            Modifier.widthIn(min = 42.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(entry.minute?.let(::clock) ?: "全天", style = MaterialTheme.typography.bodyMedium,
                fontSize = if (daySheet) 13.sp else MaterialTheme.typography.bodyMedium.fontSize,
                fontWeight = FontWeight.Medium)
            val end = entry.endMinute?.let(::clock) ?: entry.label
            if (end.isNotBlank()) Text(end, style = MaterialTheme.typography.metadata, color = secondary)
        }
        Column(Modifier.weight(1f).drawBehind {
            val x = 1.5.dp.toPx()
            drawLine(tint, Offset(x, 3.dp.toPx()), Offset(x, size.height - 3.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
        }.padding(start = 13.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ScheduleTitle(entry, style = titleStyle.copy(
                color = if (entry.done) secondary else colors.onSurface,
                textDecoration = if (entry.done) TextDecoration.LineThrough else null,
            ), maxLines = if (daySheet) 2 else 3)
            val caption = listOfNotNull(
                if (entry.day == null) entry.label.ifBlank { null } else null,
                entry.description.ifBlank { null }, if (entry.done) "已完成" else null,
            ).joinToString(" · ")
            if (caption.isNotEmpty()) Text(caption, style = MaterialTheme.typography.metadata,
                color = if (entry.conflict) colors.error else secondary)
        }
        if (daySheet) {
            // 图标与整行共用一个点击目标，避免读屏重复聚焦。
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_task_eye), null, Modifier.size(20.dp), tint = secondary)
            }
        }
    }
}

@Composable
internal fun CalendarDetails(entry: WeekEntry, task: TaskEntity, onClose: () -> Unit, onEdit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val plan = task.reminderPlan?.let(ReminderPlan::decode) ?: ReminderPlan.legacy(task.startReminder, task.dueReminder)
    val schedule = if (task.repeatRule == null) TaskSchedule.parse(task.startDate, task.startTime, task.dueDate, task.dueTime) else null
    TaskPreviewSheet(task.title, task.note, plan, task.startDate == null, onClose, onEdit, schedule) {
        val interval = entry.interval
        val timing = when {
            interval?.start != null && interval.due != null ->
                if (interval.start.toLocalDate() == interval.due.toLocalDate())
                    "${entry.day}   ${entry.timeText}"
                else "${interval.start.toLocalDate()} ${interval.start.toLocalTime()} – ${interval.due.toLocalDate()} ${interval.due.toLocalTime()}"
            entry.repeating && entry.day != null -> "${entry.day}   ${entry.timeText}"
            else -> listOfNotNull(
                task.startDate?.let { "开始  " + listOfNotNull(it, task.startTime).joinToString(" ") },
                task.dueDate?.let { "截止  " + listOfNotNull(it, task.dueTime).joinToString(" ") },
            ).joinToString("\n").ifBlank { "未安排" }
        }
        Text(timing, style = MaterialTheme.typography.bodyLarge)
        val status = listOfNotNull(entry.description.ifBlank { null }, if (entry.done) "已完成" else null)
        if (status.isNotEmpty()) Text(status.joinToString(" · "),
            color = if (entry.conflict) colors.error else colors.onSurfaceVariant)
        task.repeatDescription()?.let { Text("重复   $it", style = MaterialTheme.typography.bodyMedium) }
    }
}
