package cn.jkp.qingji.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import kotlin.math.abs

@Composable
internal fun RelativeReminderDialog(
    original: ReminderSpec?,
    start: Boolean,
    due: Boolean,
    single: Boolean,
    close: () -> Unit,
    save: (ReminderSpec) -> Unit,
) {
    var anchor by rememberSaveable { mutableStateOf(original?.anchor ?: if (start) "start" else "due") }
    val minutes = original?.minutes ?: -15
    val magnitude = abs(minutes)
    val units = mapOf(1 to "分钟", 60 to "小时", 1440 to "天")
    var factor by rememberSaveable {
        mutableIntStateOf(if (minutes == 0) 1 else units.keys.last { magnitude % it == 0 })
    }
    var count by rememberSaveable { mutableStateOf((magnitude / factor).toString()) }
    var direction by rememberSaveable { mutableIntStateOf(minutes.compareTo(0)) }
    val value = count.toIntOrNull() ?: 0
    val valid = direction == 0 || value in 1..(525600 / factor)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (original == null) "添加相对提醒" else "修改提醒") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (start && due) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QingjiFilterChip("开始时间", anchor == "start", { anchor = "start" })
                        QingjiFilterChip("截止时间", anchor == "due", { anchor = "due" })
                    }
                } else if (!single) Text(if (start) "相对开始时间" else "相对截止时间")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((key, text) in mapOf(-1 to "提前", 0 to "准时", 1 to "延后")) {
                        QingjiFilterChip(text, direction == key, {
                            if (direction == 0 && count == "0") count = "15"
                            direction = key
                        })
                    }
                }
                if (direction != 0) {
                    NumberInput(count, { count = it }, "时长", 6, valid)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        units.forEach { (scale, label) ->
                            QingjiFilterChip(label, factor == scale, { factor = scale })
                        }
                    }
                    if (!valid) Text("请输入 1 到 ${525600 / factor} ${units[factor]}", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val shift = direction * value * factor
                save(ReminderSpec(anchor, shift, strength = original?.strength ?: "normal"))
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
internal fun PersistentReminderRow(plan: ReminderPlan, onChange: (ReminderPlan) -> Unit) {
    val active = plan.intervalMinutes != 0
    var editing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).heightIn(min = 48.dp).clickable { editing = true },
            verticalArrangement = Arrangement.Center) {
            Text("持续提醒", style = MaterialTheme.typography.bodyLarge)
            Text(if (active) "每 ${plan.intervalMinutes} 分钟，最多再提醒 ${plan.maxRepeats} 次" else "最后一个计划提醒后，未完成时再次提醒",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = active, onCheckedChange = {
            if (it) editing = true else onChange(plan.copy(intervalMinutes = 0))
        }, modifier = Modifier.semantics { contentDescription = "持续提醒开关" })
    }
    if (editing) {
        var interval by rememberSaveable { mutableStateOf(if (active) plan.intervalMinutes.toString() else "30") }
        var repeats by rememberSaveable { mutableStateOf(plan.maxRepeats.toString()) }
        val validInterval = (interval.toIntOrNull() ?: 0) in 1..10080
        val validRepeats = (repeats.toIntOrNull() ?: 0) in 1..30
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("持续提醒") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("最后一个计划提醒后，若待办仍未完成，将按设定间隔再次提醒。完成待办或手动停止后结束。")
                    NumberInput(interval, { interval = it }, "间隔（分钟）", 5, validInterval)
                    if (!validInterval) Text("请输入 1 到 10080 分钟", color = MaterialTheme.colorScheme.error)
                    NumberInput(repeats, { repeats = it }, "最多再提醒次数", 2, validRepeats)
                    if (!validRepeats) Text("请输入 1 到 30 次", color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = validInterval && validRepeats, onClick = {
                    editing = false
                    onChange(plan.copy(intervalMinutes = interval.toInt(), maxRepeats = repeats.toInt()))
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun NumberInput(value: String, change: (String) -> Unit, label: String, digits: Int, valid: Boolean) {
    OutlinedTextField(
        value = value, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(label).dismissKeyboardOutside(), isError = !valid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        onValueChange = { if (it.length <= digits && it.all(Char::isDigit)) change(it) },
    )
}
