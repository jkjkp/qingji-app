package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.theme.barTitle
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.ui.components.ReminderTimeLabel
import cn.jkp.qingji.ui.components.reminderTimePreviews
import cn.jkp.qingji.ui.components.displayLabel
import cn.jkp.qingji.ui.components.strengthLabel
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiBarTitle
import cn.jkp.qingji.ui.components.QingjiIconButton

@Composable
internal fun TaskTitlePreview(task: TaskSample, onClose: () -> Unit, onEdit: () -> Unit) {
    TaskPreviewSheet(
        task.title, task.note, task.reminders(),
        task.schedule?.startDate == null, onClose, onEdit,
        schedule = task.schedule.takeIf { task.repeat.isEmpty() },
        titleStyle = MaterialTheme.typography.bodyLarge,
    ) {
        Text(task.fullTime.ifBlank { task.time.ifBlank { "未安排" } }, style = MaterialTheme.typography.bodyLarge)
        if (task.done) Text("已完成", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (task.repeat.isNotEmpty()) Text("重复   ${task.repeat}", style = MaterialTheme.typography.bodyMedium)
    }
}

/** 列表全文和日历详情共用固定顶栏及可滚动的完整内容。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskPreviewSheet(
    title: String, note: String?, plan: ReminderPlan, single: Boolean,
    onClose: () -> Unit, onEdit: () -> Unit,
    schedule: TaskSchedule?,
    titleStyle: TextStyle = MaterialTheme.typography.barTitle, details: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onClose, containerColor = colors.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            QingjiIconButton(ActionIcon.Close, "关闭待办详情", onClick = onClose)
            Text("待办详情", Modifier.weight(1f), color = colors.onSurfaceVariant)
            TextButton(onClick = onEdit) { Text("编辑", color = colors.tertiary) }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp, 8.dp, 24.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            QingjiBarTitle(title, maxLines = Int.MAX_VALUE, textStyle = titleStyle)
            details()
            if (plan.items.isNotEmpty()) {
                HorizontalDivider(color = colors.outlineVariant)
                Text("提醒", style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
                val previews = reminderTimePreviews(plan, schedule)
                plan.items.forEach { spec ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ReminderTimeLabel(spec.displayLabel(single), previews[spec], Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge)
                        Text(spec.strengthLabel(), color = colors.onSurfaceVariant)
                    }
                }
                if (plan.intervalMinutes > 0) Text("每 ${plan.intervalMinutes} 分钟，最多再提醒 ${plan.maxRepeats} 次",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            note?.takeIf { it.isNotBlank() }?.let {
                HorizontalDivider(color = colors.outlineVariant)
                Text(it, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
