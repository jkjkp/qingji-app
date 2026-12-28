package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.QingjiBarTitle
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.deletion.QingjiDeleteButton
import cn.jkp.qingji.ui.components.QingjiButton
import cn.jkp.qingji.ui.components.QingjiOutlinedButton
import cn.jkp.qingji.ui.components.QingjiTextField

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskDetails(task: TaskSample, onClose: () -> Unit, onSave: (TaskSample) -> Unit, onSlotChange: (TaskSample) -> Unit, onEdit: (() -> Unit)?, onDelete: () -> Unit) {
    var title by rememberSaveable(task.id) { mutableStateOf(task.title) }
    var note by rememberSaveable(task.id) { mutableStateOf(task.note) }
    var editing by rememberSaveable(task.id) { mutableStateOf(false) }
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                QingjiBarTitle("待办详情", Modifier.weight(1f))
                QingjiIconButton(ActionIcon.Close, "关闭待办详情", onClick = onClose)
                QingjiDeleteButton("删除待办", onClick = onDelete)
            }
            if (editing) {
                QingjiTextField(title, { title = it }, "标题", Modifier.fillMaxWidth(), isError = title.isBlank())
                if (title.isBlank()) Text("标题不能为空", color = MaterialTheme.colorScheme.error)
                QingjiTextField(note, { note = it }, "备注", Modifier.fillMaxWidth())
            } else {
                Text(task.title, style = MaterialTheme.typography.titleMedium)
                Text(task.note.ifEmpty { "暂无备注" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
            if (task.fullTime.isNotEmpty()) Text(task.fullTime, style = MaterialTheme.typography.bodyLarge)
            Text("重复   ${task.repeat.ifEmpty { "不重复" }}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (task.slots.isNotEmpty()) {
                Text("逐个勾选 · ${task.checkedSlots.size}/${task.slots.size}", style = MaterialTheme.typography.titleMedium)
                task.slots.forEach { slot ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = slot in task.checkedSlots, onCheckedChange = { checked ->
                            val slots = if (checked) task.checkedSlots + slot else task.checkedSlots - slot
                            onSlotChange(task.copy(checkedSlots = slots, done = slots.size == task.slots.size))
                        }, modifier = Modifier.semantics { contentDescription = "${task.title} $slot" })
                        Text(slot)
                    }
                }
            }
            QingjiButton(if (editing) "保存" else "编辑", {
                if (editing) onSave(task.copy(title = title.trim(), note = note.trim())) else if (onEdit != null) onEdit() else editing = true
            }, Modifier.fillMaxWidth().keyboardTap(), enabled = !editing || title.isNotBlank())
            if (!editing && task.slots.isEmpty()) QingjiOutlinedButton(if (task.done) "取消完成" else "标记完成", { onSave(task.copy(done = !task.done)) }, Modifier.fillMaxWidth())
        }
    }
}
