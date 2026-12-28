package cn.jkp.qingji.ui.tasks

/** 后台页面独占。仅当去掉一个变化项后输入顺序完全一致，才增量调整稳定排序。 */
internal class TaskOrder {
    private val comparator = compareBy<ParsedTask> { it.sortAt }.thenBy { it.task.createTime }
    private var source = emptyList<ParsedTask>()
    private var ordered = emptyList<ParsedTask>()
    private var previous: TasksDerivedState? = null
    private var previousRows = emptyList<TaskSample>()
    private var changed: Long? = null
    private var incremental = false

    fun reset() {
        source = emptyList()
        ordered = emptyList()
        previous = null
        previousRows = emptyList()
    }

    /** 标题和备注不影响时间、排序或分节。只替换一个快照，不修改已发布列表。 */
    fun edit(index: Int, item: ParsedTask): List<TaskSample> {
        val task = item.task
        val at = ordered.indexOfFirst { it.task.id == task.id }
        source = source.toMutableList().also { it[index] = item }
        ordered = ordered.toMutableList().also { it[at] = item }
        changed = task.id
        incremental = true
        return previousRows.toMutableList().also { it[at] = it[at].copy(title = task.title, note = task.note.orEmpty()) }
    }

    fun sort(input: List<ParsedTask>): List<ParsedTask> {
        incremental = false
        changed = null
        if (input.size > 10000) {
            reset()
            return input.sortedWith(comparator)
        }
        val result = adjust(input) ?: input.sortedWith(comparator)
        source = input
        ordered = result
        return result
    }

    private fun adjust(input: List<ParsedTask>): List<ParsedTask>? {
        if (previous == null || source.size != input.size) return null
        val first = input.indices.firstOrNull { input[it].task != source[it].task }
        if (first == null) {
            incremental = true
            return ordered
        }
        // 修改截止时间可能同时改变 DAO 顺序。尝试移动两个候选之一。
        for (id in setOf(input[first].task.id, source[first].task.id)) {
            val from = source.indexOfFirst { it.task.id == id }
            val to = input.indexOfFirst { it.task.id == id }
            if (from < 0 || to < 0) continue
            val same = (0 until input.lastIndex).all { i ->
                source[if (i < from) i else i + 1].task == input[if (i < to) i else i + 1].task
            }
            if (!same) continue
            val row = input[to]
            val result = ordered.toMutableList()
            val index = result.indexOfFirst { it.task.id == id }
            if (from == to && comparator.compare(result[index], row) == 0) {
                result[index] = row
            } else {
                result.removeAt(index)
                // 相同时间键保持当前 DAO 返回顺序。
                val at = result.binarySearch(row, comparator)
                val position = if (at < 0) -at - 1 else {
                    val start = result.indexOfFirst { comparator.compare(it, row) == 0 }
                    start + (0 until to).count { comparator.compare(input[it], row) == 0 }
                }
                result.add(position, row)
            }
            changed = id
            incremental = true
            return result
        }
        return null
    }

    fun groups(rows: List<TaskSample>): TasksDerivedState {
        val old = previous
        val result = if (incremental && old != null) update(old, rows)
            else deriveTasksState(rows, "", "日")
        if (rows.size <= 10000) {
            previousRows = rows
            previous = result
        }
        return result
    }

    private fun TaskSample.group() = if (done) "已完成" else section

    private fun update(old: TasksDerivedState, rows: List<TaskSample>): TasksDerivedState {
        val affected = mutableSetOf<String>()
        val id = changed
        var prior = 0
        for (row in rows) {
            if (row.id == id) {
                affected.add(row.group())
                continue
            }
            if (previousRows[prior].id == id) prior++
            val last = previousRows[prior++]
            // 重复项依赖完成记录，任务本身未改也可能跨组。
            if (last != row) {
                affected.add(last.group())
                affected.add(row.group())
            }
        }
        if (id != null) affected.add(previousRows.first { it.id == id }.group())
        if (affected.isEmpty()) return old
        val updated = affected.associateWith { ArrayList<TaskSample>() }
        for (row in rows) updated[row.group()]?.add(row)
        val done = updated["已完成"]?.apply { sortByCompletion() } ?: old.doneRows
        val overdue = updated["已逾期"] ?: old.overdue
        val groups = old.mainGroupsBySection + old.laterGroups + updated
        return dailyGroups(overdue, done, rows.size - done.size - overdue.size, old.mainSections, groups, false)
    }
}
