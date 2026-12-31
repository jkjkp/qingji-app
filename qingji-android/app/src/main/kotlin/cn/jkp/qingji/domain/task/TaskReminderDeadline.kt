package cn.jkp.qingji.domain.task

import java.time.LocalDateTime
import org.json.JSONObject

/**
 * 新建待办未给开始或截止、只给了固定提醒时，最早提醒时刻就是待办的单一时间：
 * 落为截止时间，过点按「已逾期」处理，不再只挂独立提醒落到「未安排」。
 * 已有起止的待办追加提醒不受影响，仍保留独立提醒；没有固定提醒时不改动。
 */
internal fun JSONObject.adoptReminderDeadline() {
    if (optString("startDate").isNotBlank() || optString("dueDate").isNotBlank() ||
        optString("repeatRule").isNotBlank()) return
    val raw = optString("reminderPlan")
    if (raw.isBlank()) return
    val plan = ReminderPlan.decode(raw)
    val index = plan.items.withIndex().filter { it.value.anchor == "fixed" }
        .minByOrNull { it.value.at }?.index ?: return
    val at = LocalDateTime.parse(plan.items[index].at)
    val items = plan.items.toMutableList()
    items[index] = ReminderSpec("due", strength = items[index].strength)
    val next = plan.copy(items = items)
    put("dueDate", at.toLocalDate().toString()).put("dueTime", at.toLocalTime().toString())
        .put("reminderPlan", next.encode()).put("startReminder", next.startReminder).put("dueReminder", next.dueReminder)
}
