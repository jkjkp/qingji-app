package cn.jkp.qingji.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.TimePreset
import cn.jkp.qingji.domain.search.TodoStatus
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.QingjiSpacing

private enum class TaskSheet { Status, Due, Custom }

private val primaryStatuses = listOf(TodoStatus.IN_PROGRESS, TodoStatus.OVERDUE, TodoStatus.DONE)

internal val TodoStatus.filterLabel get() = if (this == TodoStatus.OPEN) "未完成（含逾期）" else label

@Composable
internal fun TaskShortcuts(apply: (SearchFilters) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = QingjiSpacing.PageHorizontal).padding(top = 12.dp, bottom = 24.dp)) {
        Text("按状态查找", style = MaterialTheme.typography.labelLarge)
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            primaryStatuses.forEach { status ->
                SearchShortcut(status.label, taskStatusColors(status)) { apply(SearchFilters(todoStatus = status)) }
            }
        }
        Text("快捷查找", Modifier.padding(top = 20.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            maxItemsInEachRow = 2) {
            listOf(TimePreset.TODAY, TimePreset.TOMORROW, TimePreset.THIS_WEEK).forEach { preset ->
                SearchShortcut("${preset.label}到期") { apply(SearchFilters(time = TimeFilter(preset))) }
            }
            SearchShortcut("无截止日期") { apply(SearchFilters(noDeadline = true)) }
        }
    }
}

@Composable
internal fun TaskFilters(filters: SearchFilters, apply: (SearchFilters) -> Unit) {
    var sheet by rememberSaveable { mutableStateOf<TaskSheet?>(null) }
    val focus = LocalFocusManager.current
    fun open(next: TaskSheet) {
        focus.clearFocus()
        sheet = next
    }
    fun date(filter: TimeFilter? = null, none: Boolean = false) {
        sheet = null
        apply(filters.copy(time = filter, noDeadline = none))
    }
    fun status(next: TodoStatus?) {
        sheet = null
        apply(filters.copy(todoStatus = next))
    }
    val hasDate = filters.noDeadline || filters.time != null
    val due = if (filters.noDeadline) "无截止日期" else filters.time?.valueLabel() ?: "截止日期"
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SearchChip(filters.todoStatus?.filterLabel ?: "状态", filters.todoStatus != null,
            { open(TaskSheet.Status) }, filters.todoStatus?.let { { status(null) } },
            Modifier.keyboardTap(), compact = true)
        SearchChip(due, hasDate, { open(TaskSheet.Due) }, if (hasDate) ({ date() }) else null,
            Modifier.keyboardTap(), compact = true)
        if (!filters.isEmpty) TextButton(
            onClick = { apply(SearchFilters()) }, modifier = Modifier.heightIn(min = 48.dp).keyboardTap(),
        ) { Text("重置") }
    }
    when (sheet) {
        TaskSheet.Status -> FilterSheet("待办状态", { sheet = null }) {
            Option("全部状态", filters.todoStatus == null) { status(null) }
            (primaryStatuses + TodoStatus.OPEN).forEach { option ->
                Option(option.filterLabel, option == filters.todoStatus) { status(option) }
            }
        }
        TaskSheet.Due -> FilterSheet("截止日期", { sheet = null }) {
            Option("不限日期", !hasDate) { date() }
            TimePreset.entries.filterNot { it == TimePreset.CUSTOM }.forEach { preset ->
                Option(preset.label, preset == filters.time?.preset) { date(TimeFilter(preset)) }
            }
            Option("无截止日期", filters.noDeadline) { date(none = true) }
            Option("自定义范围", filters.time?.preset == TimePreset.CUSTOM) { sheet = TaskSheet.Custom }
        }
        TaskSheet.Custom -> DateRangeDialog(
            initial = filters.time?.takeIf { it.preset == TimePreset.CUSTOM },
            onDismiss = { sheet = null },
            onConfirm = { start, end -> date(TimeFilter(TimePreset.CUSTOM, start, end)) },
        )
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterSheet(title: String, dismiss: () -> Unit, choices: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(title, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .selectableGroup().padding(bottom = 16.dp)) { choices() }
        }
    }
}

@Composable
internal fun Option(label: String, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = color)
        if (selected) QingjiIcon(ActionIcon.Check, size = 20.dp, tint = color)
    }
}
