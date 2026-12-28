package cn.jkp.qingji.ui.tasks

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import cn.jkp.qingji.ui.components.TaskDateTimeDialog
import java.time.LocalDate
import kotlinx.coroutines.delay

internal data class PostponeRequest(
    val task: TaskSample, val date: LocalDate, val time: String?, val deadlineOnly: Boolean,
)

@Composable
internal fun PostponeDialogs(ui: TasksUiState, today: LocalDate, actions: TaskListActions) {
    ui.picker?.let { (task, only) ->
        val schedule = task.schedule
        val start = !only && schedule?.startDate != null
        val initialTime = (if (start) schedule.startTime else schedule?.dueTime)?.toString().orEmpty()
        TaskDateTimeDialog(
            label = if (only) "截止" else if (start) "新开始" else "推迟",
            date = today.toString(), time = initialTime, allowClear = false,
            onDismiss = { ui.picker = null },
            onConfirm = { date, time ->
                ui.picker = null
                actions.postponeOne(task, LocalDate.parse(date), time, only)
            },
        )
    }
}

/** 与 LazyColumn 的空占位、段头和折叠规则一致，定位使用最新分组结果。 */
private fun TasksDerivedState.position(id: Long, toggled: Set<String>): Int? {
    var index = 0
    for ((section, rows) in mainGroupsBySection.toList() + laterGroups) {
        if (rows.isEmpty()) {
            if (doingLayout.showEmptyDayPlaceholders && section in anchoredEmptySections) index++
            continue
        }
        index++
        if (isSectionCollapsed(section, doingLayout.collapsedByDefault(section), toggled)) continue
        val within = rows.indexOfFirst { it.id == id }
        if (within >= 0) return index + within
        index += rows.size
    }
    return null
}

@Composable
internal fun RevealMovedTask(ui: TasksUiState, groups: TasksDerivedState, list: LazyListState) {
    val id = ui.reveal
    LaunchedEffect(id, groups) {
        if (id == null || groups.overdue.any { it.id == id }) return@LaunchedEffect
        val section = (groups.mainGroupsBySection.toList() + groups.laterGroups)
            .firstOrNull { (_, rows) -> rows.any { it.id == id } }?.first
        if (section != null) {
            ui.toggledSections = if (groups.doingLayout.collapsedByDefault(section))
                ui.toggledSections + section else ui.toggledSections - section
            groups.position(id, ui.toggledSections)?.let { list.requestScrollToItem(it) }
            ui.highlight = id
        }
        ui.reveal = null
    }
    LaunchedEffect(ui.highlight) {
        if (ui.highlight != null) {
            delay(1800)
            ui.highlight = null
        }
    }
}
