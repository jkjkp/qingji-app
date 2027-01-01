package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.task.TaskWeek
import java.time.LocalDate
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.smallMetadata

@Composable
internal fun MonthGrid(days: List<LocalDate>, today: LocalDate, data: TaskWeek, onDay: (LocalDate) -> Unit) {
    val padding = days.first().dayOfWeek.value - 1
    val colors = MaterialTheme.colorScheme
    Row(Modifier.padding(vertical = 12.dp)) {
        for (name in "一二三四五六日") {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(name.toString(), style = MaterialTheme.typography.metadata, color = colors.onSurfaceVariant)
            }
        }
    }
    repeat((padding + days.size + 6) / 7) { row ->
        HorizontalDivider()
        Row {
            repeat(7) { col ->
                val date = days.getOrNull(row * 7 + col - padding)
                if (date == null) Spacer(Modifier.weight(1f)) else {
                    val entries = data.days[date].orEmpty()
                    Column(Modifier.weight(1f).heightIn(min = 80.dp).clickable { onDay(date) }
                        .semantics { contentDescription = "打开${date}日视图" }.padding(2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val current = date == today
                        CalendarDayNumber(date.dayOfMonth, current,
                            if (current) colors.onPrimary else colors.onSurface,
                            if (current) Modifier.background(colors.primary, CircleShape) else Modifier, 28.dp)
                        LunarLabel(date)
                        entries.take(2).forEach { item ->
                            ScheduleTitle(item, Modifier.fillMaxWidth().padding(top = 2.dp).scheduleStyle(item).padding(2.dp))
                        }
                        if (entries.size > 2) Text("+${entries.size - 2}", style = MaterialTheme.typography.smallMetadata)
                    }
                }
            }
        }
    }
}
