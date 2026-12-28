package cn.jkp.qingji.ui.tasks

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 状态仅服务于设计样例，待真实数据接入时替换。 */
@Stable
class TasksState(initialTasks: List<TaskSample> = taskSamples) {
    var tasks by mutableStateOf(initialTasks)
        private set

    fun update(task: TaskSample) {
        tasks = tasks.map { if (it.id == task.id) task else it }
    }

    fun remove(task: TaskSample) {
        tasks = tasks.filterNot { it.id == task.id }
    }

    fun restore(task: TaskSample) {
        tasks = (tasks + task).sortedBy { it.id }
    }
}
