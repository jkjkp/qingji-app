package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.DeleteKind
import cn.jkp.qingji.domain.DeletePlan
import cn.jkp.qingji.domain.DeleteStore
import cn.jkp.qingji.domain.UndoDeletion
import cn.jkp.qingji.domain.taskImpact
import cn.jkp.qingji.ui.components.deletion.Item
import cn.jkp.qingji.ui.components.deletion.Selection

internal fun TasksDerivedState.selectableIds(tab: String, toggled: Set<String>): Set<Long> = buildSet {
    fun addRows(rows: List<TaskSample>) { rows.forEach { add(it.id) } }
    when (tab) {
        "over" -> addRows(overdue)
        "done" -> addRows(doneRows)
        else -> {
            mainSections.forEach {
                if (!isSectionCollapsed(it, false, toggled)) addRows(mainGroupsBySection[it].orEmpty())
            }
            laterGroups.forEach { (section, rows) ->
                if (!isSectionCollapsed(section, doingLayout.collapsedByDefault(section), toggled)) addRows(rows)
            }
        }
    }
}

@Composable
internal fun SelectedTaskRow(selection: Selection, task: TaskSample) {
    selection.Item(task.id, open = {}) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(task.title, style = MaterialTheme.typography.bodyMedium)
                if (task.repeat.isNotBlank()) Text(task.repeat, style = MaterialTheme.typography.bodySmall)
            }
            Text(task.time, style = MaterialTheme.typography.bodySmall)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
}

// 仅用于没有持久化仓库的设计样例，保持页面预览和交互测试共用确认流程。
@Composable
internal fun sampleDeletions(
    tasks: List<TaskSample>,
    delete: suspend (TaskSample) -> Boolean,
    restore: suspend (TaskSample) -> Boolean,
): DeleteStore {
    val rows by rememberUpdatedState(tasks)
    val remove by rememberUpdatedState(delete)
    val recover by rememberUpdatedState(restore)
    return remember {
        DeleteStore { ids ->
            val selected = rows.filter { it.id in ids }
            require(selected.size == ids.size)
            DeletePlan(DeleteKind.Task, ids.size, selected.take(3).map { it.title },
                taskImpact(selected.count { it.repeat.isNotBlank() })) {
                selected.forEach { check(remove(it)) }
                val undo: UndoDeletion = { selected.forEach { check(recover(it)) } }
                undo
            }
        }
    }
}
