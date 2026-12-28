package cn.jkp.qingji.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.task.commonFixedReminders
import cn.jkp.qingji.domain.task.reminderSuggestions
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.rememberAppContainer
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun ReminderPlan.displaySummary(single: Boolean): String =
    if (single) summary().replace("截止时", "准时").replace("截止前", "提前").replace("截止后", "延后")
    else summary()

internal fun ReminderSpec.displayLabel(single: Boolean): String =
    ReminderPlan(listOf(this)).displaySummary(single)

internal fun ReminderSpec.strengthLabel() = when (strength) {
    "strong" -> "强提醒"
    "important" -> "重要"
    else -> "普通"
}

private fun ReminderSpec.sameTime(other: ReminderSpec) = anchor == other.anchor && minutes == other.minutes && at == other.at

/** 编辑草稿只在点「完成」时提交，返回和下滑均放弃本次修改。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderPlanSheet(
    plan: ReminderPlan,
    start: Boolean,
    due: Boolean,
    title: String = "",
    repeating: Boolean = false,
    singleMode: Boolean = false,
    defaults: Boolean = false,
    schedule: TaskSchedule? = null,
    onDismiss: () -> Unit,
    onConfirm: (ReminderPlan) -> Unit,
) {
    var raw by rememberSaveable { mutableStateOf(plan.encode()) }
    val draft = remember(raw) { ReminderPlan.decode(raw) }
    val items = draft.items
    var message by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableIntStateOf(-1) }
    var dialog by rememberSaveable { mutableStateOf("") }
    val original = items.getOrNull(editing)
    val colors = MaterialTheme.colorScheme
    fun replace(next: ReminderPlan) {
        message = ""
        raw = next.encode()
    }
    fun save(item: ReminderSpec) {
        val index = if (dialog.isNotEmpty()) editing else -1
        dialog = ""
        editing = -1
        if (item.anchor == "fixed") {
            val now = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault())
            if (!LocalDateTime.parse(item.at).atZone(now.zone).isAfter(now)) {
                message = "提醒时间已过，请选择未来的时间"
                return
            }
        }
        if (items.indices.any { it != index && items[it].sameTime(item) }) {
            message = "已添加该提醒"
            return
        }
        val updated = items.toMutableList()
        if (index in items.indices) updated[index] = item else updated.add(item)
        replace(draft.copy(items = updated))
    }
    fun open(type: String, index: Int = -1) {
        message = ""
        editing = index
        dialog = type
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            QingjiIconButton(ActionIcon.Close, "取消提醒设置", onClick = onDismiss)
            Text(if (defaults) "默认提醒组合" else "设置提醒", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { onConfirm(draft) }, modifier = Modifier.testTag("confirmReminderPlan")) { Text("完成") }
        }
        if (message.isNotEmpty()) Text(message, Modifier.padding(horizontal = 24.dp), color = colors.error)
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            if (defaults) Hint("仅应用于新安排的时间。单点待办使用截止规则，已有待办不受影响。")
            if (repeating) Hint("相对时间按每次待办提醒，指定日期只提醒本次。")
            if (items.any { it.anchor == "fixed" }) Hint("指定日期的提醒不会随待办改期。")
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (items.isEmpty()) "不提醒" else "已选 ${items.size} 个提醒", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
                if (items.isNotEmpty()) TextButton(onClick = { replace(ReminderPlan()) }) { Text("不提醒") }
            }
            val previews = reminderTimePreviews(draft, schedule.takeUnless { defaults || repeating })
            items.forEachIndexed { index, item ->
                ReminderItemRow(item, singleMode, previews[item], onEdit = {
                    open(if (item.anchor == "fixed") "fixed" else "relative", index)
                }, onStrength = { strength ->
                    replace(draft.copy(items = items.toMutableList().apply { set(index, item.copy(strength = strength)) }))
                }, onRemove = {
                    replace(if (items.size == 1) ReminderPlan() else draft.copy(items = items.filterIndexed { i, _ -> i != index }))
                })
            }
            HorizontalDivider(color = colors.outlineVariant)
            if (items.size < 32) {
                ReminderChoices(start, due, singleMode, title, items, ::save)
                if (start || due) {
                    AddRule("自定义提前或延后") { open("relative") }
                } else Hint("可直接指定提醒日期和时间，添加待办时间后也可设置提前或延后。")
                if (!defaults) AddRule("指定日期和时间") { open("fixed") }
            } else Hint("已添加 32 个提醒，移除后可以继续添加。")
            if (items.isNotEmpty()) {
                HorizontalDivider(color = colors.outlineVariant)
                PersistentReminderRow(draft, ::replace)
            }
            if (defaults) TextButton(onClick = { replace(ReminderPlan.legacy(true, true)) }) { Text("恢复默认组合") }
        }
    }
    when (dialog) {
        "relative" -> RelativeReminderDialog(original, start, due, singleMode, { dialog = "" }, ::save)
        "fixed" -> TaskDateTimeDialog("提醒", original?.at?.substringBefore('T').orEmpty(),
            original?.at?.substringAfter('T').orEmpty(), onDismiss = { dialog = "" },
            onConfirm = { day, time ->
                save(ReminderSpec("fixed", at = "${day}T$time", strength = original?.strength ?: "normal"))
            }, allowClear = false, requireTime = true)
    }
}

@Composable
private fun ReminderItemRow(
    item: ReminderSpec, single: Boolean, preview: String?,
    onEdit: () -> Unit, onStrength: (String) -> Unit, onRemove: () -> Unit,
) {
    val label = item.displayLabel(single)
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 52.dp).clickable(onClickLabel = "编辑提醒", onClick = onEdit),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QingjiIcon(ActionIcon.Check, size = 18.dp, tint = colors.primary)
            ReminderTimeLabel(label, preview, Modifier.padding(vertical = 6.dp))
        }
        Box {
            TextButton(onClick = { open = true }) {
                Text(item.strengthLabel())
                QingjiChevron(Modifier.size(16.dp), direction = ChevronDirection.Down, tint = colors.primary)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                listOf("normal" to "普通通知", "important" to "重要 · 优先通知", "strong" to "强提醒 · 允许时全屏")
                    .forEach { (value, text) ->
                        DropdownMenuItem(text = { Text(text) }, onClick = { open = false; onStrength(value) })
                    }
            }
        }
        QingjiIconButton(ActionIcon.Close, "移除提醒 $label", onClick = onRemove)
    }
}

@Composable
private fun ReminderChoices(
    start: Boolean, due: Boolean, single: Boolean, title: String,
    selected: List<ReminderSpec>, onAdd: (ReminderSpec) -> Unit,
) {
    val repo = rememberAppContainer()?.tasks
    val history by produceState(emptyList<ReminderPlan>(), repo) {
        if (repo != null) value = withContext(Dispatchers.Default) {
            repo.recentReminderPlans().map(ReminderPlan::decode)
        }
    }
    val suggested = remember(history, title, start, due) {
        if (start || due) reminderSuggestions(title, start, due, history)
        else commonFixedReminders(history, Instant.ofEpochMilli(SystemTimeProvider.nowMillis())
            .atZone(ZoneId.systemDefault()).toLocalDateTime())
    }
    val presets = buildList {
        if (start) listOf(0, -10, -30, -60).forEach { add(ReminderSpec("start", it)) }
        if (due) (if (start) listOf(0, -30) else listOf(0, -10, -30, -60, -1440)).forEach {
            add(ReminderSpec("due", it))
        }
    }
    for ((name, choices) in listOf("推荐" to suggested, "快捷添加" to (presets - suggested.toSet()))) {
        // 已添加的规则从快捷区移除，由上方已选列表呈现，避免同一文案在面板中出现两次。
        val available = choices.filterNot { item -> selected.any { it.sameTime(item) } }
        if (available.isEmpty()) continue
        Text(name, Modifier.padding(top = 16.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 开始与截止各自成组，避免两类预设交错换行；仅一种锚点时不再加小标题。
        val groups = listOf("start" to "开始", "due" to "截止", "fixed" to "指定日期").mapNotNull { (anchor, label) ->
            available.filter { it.anchor == anchor }.takeIf { it.isNotEmpty() }?.let { label to it }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { (label, group) ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (groups.size > 1) Text(label, Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        group.forEach { item ->
                            QingjiFilterChip(item.displayLabel(single), false, { onAdd(item) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddRule(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QingjiIcon(ActionIcon.Add, size = 20.dp, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
