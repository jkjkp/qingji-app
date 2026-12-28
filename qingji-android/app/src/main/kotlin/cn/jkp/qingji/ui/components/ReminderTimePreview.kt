package cn.jkp.qingji.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.reminder.alertStore
import cn.jkp.qingji.reminder.defaultTime
import cn.jkp.qingji.ui.feature.rememberLocalCalendarState
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val displayTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

/** 未取得设置前不推算只有日期的相对提醒。设置里没有覆盖值才沿用排期的初始时间。 */
@Composable
internal fun rememberReminderDefaultTime(): LocalTime? {
    val context = LocalContext.current
    val time by remember(context) {
        context.alertStore.data.map { LocalTime.parse(it[defaultTime] ?: "09:00") }.distinctUntilChanged()
    }.collectAsState(initial = null)
    return time
}

/** 预览复用实际闹钟的本地时区解析与偏移计算。重复待办和默认模板没有单一的触发日。 */
@Composable
internal fun reminderTimePreviews(plan: ReminderPlan, schedule: TaskSchedule?): Map<ReminderSpec, String> {
    if (schedule == null || plan.items.isEmpty()) return emptyMap()
    val clock = rememberLocalCalendarState()
    val needsDefault = schedule.startDate != null && schedule.startTime == null ||
        schedule.dueDate != null && schedule.dueTime == null
    val fallback = if (needsDefault) {
        rememberReminderDefaultTime() ?: return emptyMap()
    } else LocalTime.MIDNIGHT
    val times = remember(plan.items, schedule, fallback, clock.zone) {
        val start = schedule.startDate?.atTime(schedule.startTime ?: fallback)
        val due = schedule.dueDate?.atTime(schedule.dueTime ?: fallback)
        plan.items.mapNotNull { spec -> spec.fireTime(start, due, clock.zone)?.let { spec to it } }
    }
    // 仅在每个触发点更新「已过」状态；离开界面会取消等待。
    val now by produceState(clock.nowMillis, clock, times) {
        value = SystemTimeProvider.nowMillis()
        times.map { it.second }.distinct().sorted().forEach { at ->
            if (at > value) {
                delay(at - value)
                value = SystemTimeProvider.nowMillis()
            }
        }
    }
    return remember(times, clock.zone, now) {
        val counts = times.groupingBy { it.second }.eachCount()
        times.associate { (spec, at) ->
            spec to buildList {
                if (spec.anchor != "fixed") add(displayTime.format(Instant.ofEpochMilli(at).atZone(clock.zone)))
                if (at <= now) add("已过")
                if (counts.getValue(at) > 1) add("同刻合并")
            }.joinToString(" · ")
        }
    }
}

@Composable
internal fun ReminderTimeLabel(label: String, preview: String?, modifier: Modifier = Modifier,
                               style: TextStyle = MaterialTheme.typography.bodyMedium) {
    Column(modifier) {
        Text(label, style = style)
        if (!preview.isNullOrEmpty()) Text(preview, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
