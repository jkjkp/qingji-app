package cn.jkp.qingji.ui.reminder

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.reminder.isAlertDue
import cn.jkp.qingji.reminder.snoozeChoices
import cn.jkp.qingji.ui.components.TaskDateTimeDialog
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@Composable
internal fun SnoozeOptions(onSelect: (Long) -> Unit, onStop: (() -> Unit)?, onCancel: () -> Unit) {
    val control = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    var picker by rememberSaveable { mutableStateOf(false) }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val choices = snoozeChoices(SystemTimeProvider.nowMillis(), zone)
    Text("仅调整这次通知，待办时间保持不变。", style = MaterialTheme.typography.bodyMedium)
    if (invalid) Text("请选择一个未来的提醒时间。", color = MaterialTheme.colorScheme.error)
    for (choice in choices) {
        OutlinedButton(onClick = {
            // 停留在页面时跨过了某个时刻，点击时重新核对。
            val current = snoozeChoices(SystemTimeProvider.nowMillis(), ZoneId.systemDefault())
                .firstOrNull { it.label == choice.label }
            if (current != null) onSelect(current.at) else invalid = true
        }, modifier = control) { Text(choice.label) }
    }
    OutlinedButton(onClick = { picker = true }, modifier = control) { Text("指定日期和时间") }
    HorizontalDivider()
    if (onStop != null) TextButton(onClick = onStop, modifier = control) { Text("停止本次持续提醒") }
    TextButton(onClick = onCancel, modifier = control) { Text("取消") }

    if (picker) {
        val initial = remember {
            Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(zone).plusHours(1).withSecond(0).withNano(0)
        }
        TaskDateTimeDialog("稍后提醒", initial.toLocalDate().toString(), initial.toLocalTime().toString(),
            onDismiss = { picker = false },
            onConfirm = { date, time ->
                picker = false
                val at = LocalDateTime.parse("${date}T$time").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (isAlertDue(at, SystemTimeProvider.nowMillis())) invalid = true else onSelect(at)
            }, allowClear = false, requireTime = true,
        )
    }
}
