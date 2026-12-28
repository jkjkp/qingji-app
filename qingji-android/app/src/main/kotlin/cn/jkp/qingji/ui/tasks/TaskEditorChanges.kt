package cn.jkp.qingji.ui.tasks

import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.reminderPlanForEditor

/** 进入完整待办页时展示的初始提醒方案，用于判断用户是否改动了提醒。 */
internal fun taskBaselineReminders(task: TaskEntity?, original: ReminderPlan?, defaults: ReminderPlan?): ReminderPlan? {
    if (defaults == null) return null
    val hadStart = task?.startDate != null
    val hadDue = task?.dueDate != null || task?.repeatRule != null
    return reminderPlanForEditor(original, hadStart, hadDue, hadStart, hadDue, defaults, null)
}

/** 完整待办页仅在内容相对原记录有改动时允许保存，与账目编辑页一致。 */
internal fun taskDetailsChanged(
    task: TaskEntity,
    title: String,
    note: String,
    startDate: String,
    startTime: String,
    dueDate: String,
    dueTime: String,
    repeatRule: String?,
    typeId: Long?,
    reminderPlan: String,
    baselineReminderPlan: String?,
): Boolean =
    title.trim() != task.title.trim() ||
        note.trim() != task.note.orEmpty().trim() ||
        startDate.trim() != task.startDate.orEmpty().trim() ||
        startTime.trim() != task.startTime.orEmpty().trim() ||
        dueDate.trim() != task.dueDate.orEmpty().trim() ||
        dueTime.trim() != task.dueTime.orEmpty().trim() ||
        repeatRule != task.repeatRule ||
        typeId != task.typeId ||
        (baselineReminderPlan != null && reminderPlan != baselineReminderPlan)
