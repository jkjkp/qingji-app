package cn.jkp.qingji.ui.tasks

import androidx.compose.runtime.Immutable

/** 待办页列表派生数据：一次遍历完成搜索筛选、三标签计数与分节归组，供 remember 复用。 */
@Immutable
internal data class TasksDerivedState(
    val overdue: List<TaskSample>,
    val doneRows: List<TaskSample>,
    val doingTotal: Int,
    val doingLayout: DoingListLayout,
    val mainSections: List<String>,
    val mainGroupsBySection: Map<String, List<TaskSample>>,
    val laterGroups: List<Pair<String, List<TaskSample>>>,
    val anchoredEmptySections: Set<String>,
)

/**
 * 通知深链定位待办时落到的标签：已完成 → done、已逾期 → over、其余 → doing。
 * 直接读列表行已算好的 section/done，与三标签口径保持一致。
 */
internal fun taskTab(row: TaskSample?): String? = when {
    row == null -> null
    row.done -> "done"
    row.section == "已逾期" -> "over"
    else -> "doing"
}

private val laterSections = listOf("下周", "更晚", "未安排")
private val emptyDaySections = setOf("今天", "明天")

// 只排序本次新建的分组。同一毫秒保持原顺序，到期结束但从未勾选的重复项排在最后。
internal fun MutableList<TaskSample>.sortByCompletion() = sortByDescending { it.completedTime }

internal fun deriveTasksState(tasks: List<TaskSample>, query: String, view: String): TasksDerivedState {
    // 抽屉的周 / 月 / 年探索视图仍按分节裁剪（需求外待确认探索），「日」为完整 A 版分段。
    val viewSections = when (view) {
        "周" -> listOf("常规", "今天", "明天", "本周")
        "月" -> listOf("常规", "今天", "明天", "本周", "下周")
        "年" -> listOf("常规", "今天", "明天", "本周", "下周", "更晚")
        else -> listOf("常规", "今天", "明天", "本周", "下周", "更晚", "未安排")
    }
    val mainSections = viewSections.filterNot { it in laterSections }
    val doingBySection = HashMap<String, MutableList<TaskSample>>()
    val overdue = ArrayList<TaskSample>()
    val doneRows = ArrayList<TaskSample>()
    var doingTotal = 0
    for (task in tasks) {
        // 三状态标签严格互斥：进行中仅统计未逾期且未完成项，与列表内容口径一致。
        if (!task.done && task.section != "已逾期") doingTotal++
        val matches = task.title.contains(query, true) || task.note.contains(query, true)
        if (!matches) continue
        when {
            task.done -> doneRows.add(task)
            task.section == "已逾期" -> overdue.add(task)
            task.section in viewSections -> doingBySection.getOrPut(task.section) { ArrayList() }.add(task)
        }
    }
    doneRows.sortByCompletion()
    return dailyGroups(overdue, doneRows, doingTotal, mainSections, doingBySection, query.isNotBlank())
}

internal fun dailyGroups(
    overdue: List<TaskSample>, doneRows: List<TaskSample>, doingTotal: Int, mainSections: List<String>,
    groups: Map<String, List<TaskSample>>, searching: Boolean,
): TasksDerivedState {
    val mainGroupsBySection = mainSections.associateWith { groups[it].orEmpty() }
    val laterGroups = laterSections.mapNotNull { section ->
        groups[section]?.takeIf { it.isNotEmpty() }?.let { section to it }
    }
    val hasMainRows = mainGroupsBySection.values.any { it.isNotEmpty() }
    return TasksDerivedState(
        overdue = overdue,
        doneRows = doneRows,
        doingTotal = doingTotal,
        doingLayout = doingListLayout(
            hasMainRows = hasMainRows,
            hasLaterRows = laterGroups.isNotEmpty(),
            searching = searching,
        ),
        mainSections = mainSections,
        mainGroupsBySection = mainGroupsBySection,
        laterGroups = laterGroups,
        anchoredEmptySections = emptyDaySections,
    )
}
