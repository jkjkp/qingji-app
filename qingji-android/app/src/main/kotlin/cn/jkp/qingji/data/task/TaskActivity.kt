package cn.jkp.qingji.data.task

import cn.jkp.qingji.data.activity.ActivitySnapshot
import cn.jkp.qingji.data.activity.change
import cn.jkp.qingji.data.activity.excerpt
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.ReminderPlan

private fun TaskEntity.start() = startDate?.let { listOfNotNull(it, startTime).joinToString(" ") }
private fun TaskEntity.due() = dueDate?.let { listOfNotNull(it, dueTime).joinToString(" ") }
private fun TaskEntity.repeatText() = repeatDescription()?.excerpt()

internal fun TaskEntity.repeatDescription() = repeatRule?.let { RepeatRule.decode(it).description() }

internal fun TaskEntity.snapshot(old: TaskEntity? = null, typeName: String? = null): ActivitySnapshot {
    val repeat = repeatText()
    val changes = buildList<String> {
        if (old == null) return@buildList
        if (old.typeId != typeId) add(typeName?.let { "类型改为 $it" } ?: "清除类型")
        if (old.tentative != tentative) add(if (tentative) "标为待定" else "取消待定")
        change("标题", old.title, title)
        change("备注", old.note, note)
        change("开始", old.start(), start())
        change("截止", old.due(), due())
        if (old.repeatRule != repeatRule) change("重复", old.repeatText(), repeat)
        if (old.reminderPlan != reminderPlan) {
            val plan = reminderPlan?.let(ReminderPlan::decode) ?: ReminderPlan.legacy(startReminder, dueReminder)
            add("提醒改为 ${plan.summary()}")
            return@buildList
        }
        if (old.startReminder != startReminder) add(if (startReminder) "开启开始提醒" else "关闭开始提醒")
        if (old.dueReminder != dueReminder) add(if (dueReminder) "开启截止提醒" else "关闭截止提醒")
    }
    val detail = listOfNotNull(
        typeName?.takeIf { old == null },
        "待定".takeIf { old == null && tentative },
        due()?.takeIf { old == null || old.due() == it }?.let { "截止 $it" },
        repeat?.takeIf { old == null || old.repeatRule == repeatRule },
    ).joinToString(" · ")
    return ActivitySnapshot(title.excerpt(), detail, changes = changes)
}
