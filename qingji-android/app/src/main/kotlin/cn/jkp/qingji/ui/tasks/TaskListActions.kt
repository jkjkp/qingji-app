package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.domain.task.TaskTimeSections
import cn.jkp.qingji.domain.time.SystemTimeProvider
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class PostponeNotice(
    val message: String,
    val durationMillis: Long = 4_000,
    val taskId: Long? = null,
    val undo: (suspend () -> Boolean)? = null,
    val isError: Boolean = false,
)

internal class TaskListActions(
    private val scope: CoroutineScope,
    private val today: LocalDate,
    private val onPostpone: (suspend () -> Int)?,
    private val onUndoPostponeAll: (suspend () -> Boolean)?,
    private val onPostponeOne: (suspend (TaskSample, LocalDate, String?, Boolean) -> (suspend () -> Boolean)?)?,
    private val ui: TasksUiState,
) {
    // 写入照常完成，但较晚返回的旧操作不能覆盖后来操作的撤销入口。
    private fun runAction(failure: String, action: suspend () -> PostponeNotice) {
        val version = ++ui.postponeVersion
        scope.launch {
            val notice = try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                PostponeNotice(e.message ?: failure, isError = true)
            } catch (_: Exception) {
                PostponeNotice(failure, isError = true)
            }
            if (version == ui.postponeVersion) ui.notice = notice
        }
    }

    fun undo(notice: PostponeNotice) {
        val restore = notice.undo ?: return
        if (ui.notice !== notice) return
        ui.notice = null
        runAction("撤销失败") {
            if (restore()) PostponeNotice("已撤销", 1_500) else PostponeNotice("撤销失败", isError = true)
        }
    }

    fun postponeAll() {
        val action = onPostpone ?: return
        runAction("推迟失败，请重试") {
            val count = action()
            when {
                count < 0 -> PostponeNotice("推迟失败，请重试", isError = true)
                count == 0 -> PostponeNotice("没有需要推迟的逾期")
                else -> PostponeNotice("$count 项已移至今天", 2_000, undo = onUndoPostponeAll)
            }
        }
    }

    fun postponeOne(task: TaskSample, targetDate: LocalDate, targetTime: String? = null, only: Boolean = false) {
        apply(PostponeRequest(task, targetDate, targetTime, only))
    }

    fun apply(request: PostponeRequest) {
        val (task, targetDate, targetTime, only) = request
        val action = onPostponeOne ?: return
        runAction("推迟失败，请重试") {
            val undo = action(task, targetDate, targetTime, only)
                ?: return@runAction PostponeNotice("推迟失败：待办已不存在", isError = true)
            val clearTime = targetTime != null && targetTime.isBlank()
            val parsedTime = targetTime?.trim()?.takeIf(String::isNotBlank)?.let(LocalTime::parse)
            val next = task.schedule?.movedTo(targetDate, parsedTime, only, clearTime)
            val nowTime = Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(ZoneId.systemDefault()).toLocalTime()
            val stillOverdue = next != null && TaskTimeSections.isOverdue(next.dueDate, next.dueTime, today.atTime(nowTime))
            val shownTime = if (stillOverdue) next.dueTime?.toString() else targetTime?.trim()?.ifEmpty { null }
            val label = postponeFeedbackLabel(today, targetDate, shownTime)
            val prefix = if (only) "截止改为" else "已移至"
            val suffix = when {
                !stillOverdue -> ""
                next.dueTime != null -> "（该时段已过）"
                else -> "（已过）"
            }
            PostponeNotice("$prefix$label$suffix", 2_000, if (stillOverdue) null else task.id, undo)
        }
    }
}
