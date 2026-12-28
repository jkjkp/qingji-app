package cn.jkp.qingji.data.task

import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.TaskSchedule
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime

data class TaskDetailsInput(
    val title: String,
    val note: String,
    val startDate: String,
    val startTime: String,
    val dueDate: String,
    val dueTime: String,
    val startReminder: Boolean = false,
    val dueReminder: Boolean = false,
    val repeatRule: String? = null,
    // 未提供日历信息的入口（如对话修改）保留原类型与兼容字段。
    val style: TaskStyle? = null,
    val reminderPlan: String? = null,
) {
    fun validated(): TaskDetailsInput {
        val plan = reminderPlan?.let(ReminderPlan::decode)
        val input = copy(
            startReminder = plan?.startReminder ?: startReminder,
            dueReminder = plan?.dueReminder ?: dueReminder,
            reminderPlan = plan?.encode(),
            title = title.trim(),
            note = note.trim(),
            startDate = startDate.trim(),
            startTime = startTime.trim(),
            dueDate = dueDate.trim(),
            dueTime = dueTime.trim(),
        )
        require(input.title.isNotEmpty()) { "标题不能为空" }
        for ((date, time) in listOf(input.startDate to input.startTime, input.dueDate to input.dueTime)) {
            require(date.isNotEmpty() || time.isEmpty()) { "请先填写日期" }
            try {
                if (date.isNotEmpty()) LocalDate.parse(date)
                if (time.isNotEmpty()) {
                    require(time.matches(Regex("\\d{2}:\\d{2}")))
                    LocalTime.parse(time)
                }
            } catch (e: DateTimeException) {
                throw IllegalArgumentException("日期或时间格式无效，请使用 YYYY-MM-DD 和 HH:mm", e)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("日期或时间格式无效，请使用 YYYY-MM-DD 和 HH:mm", e)
            }
        }
        val rule = input.repeatRule?.let(RepeatRule::decode)
        plan?.validateFor(input.startDate.isNotEmpty(), input.dueDate.isNotEmpty(), rule)
        require(!input.startReminder || input.startDate.isNotEmpty()) { "请先选择开始日期" }
        require(!input.dueReminder || input.dueDate.isNotEmpty() || input.repeatRule != null) { "请先选择截止日期" }
        if (rule != null) {
            require(rule.next(rule.anchor, emptySet()) != null) { "日期范围内没有重复日" }
        }
        if (input.startDate.isNotEmpty() && input.dueDate.isNotEmpty()) {
            val aligned = TaskSchedule.parse(input.startDate, input.startTime, input.dueDate, input.dueTime)
                .withDueChanged(LocalDate.parse(input.dueDate), input.dueTime.ifEmpty { null }?.let(LocalTime::parse))
            return input.copy(
                startDate = aligned.startDate?.toString().orEmpty(),
                startTime = aligned.startTime?.toString().orEmpty(),
                dueDate = aligned.dueDate?.toString().orEmpty(),
                dueTime = aligned.dueTime?.toString().orEmpty(),
            )
        }
        return input
    }
}
