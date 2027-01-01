package cn.jkp.qingji.reminder

import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.domain.task.ReminderPlan
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

internal data class Alert(
    val task: TaskEntity,
    val kind: String,
    val time: Long,
    val occurrence: String = "once",
    val strength: String = "strong",
    val intervalMinutes: Int = 0,
    val maxRepeats: Int = 3,
) {
    // 保留旧标识，升级时已投递的通知动作、稍后时间与闹钟仍能定位原任务。
    val key = "${task.id}/$kind/$occurrence/$time"

    /** 提前和稍后通知都显示实际事项日，不把触发日误作农历生日。 */
    fun lunarLabel(): String {
        if (task.repeatRule?.startsWith("L1:") != true || occurrence == "once") return ""
        val date = LocalDate.parse(occurrence.take(10))
        val lunar = cn.jkp.qingji.domain.calendar.LunarCalendar.from(date) ?: return ""
        return " · 事项 $date 农历${lunar.label}"
    }
}

internal fun TaskEntity.alertPlan() = reminderPlan?.let(ReminderPlan::decode)
    ?: ReminderPlan.legacy(startReminder, dueReminder)

internal fun atLocal(day: String?, hour: String?, default: LocalTime) =
    day?.let { LocalDate.parse(it).atTime(hour?.let(LocalTime::parse) ?: default) }

internal fun TaskEntity.alerts(default: LocalTime, zone: ZoneId): List<Alert> {
    if (isDeleted || completedTime != null) return emptyList()
    val plan = alertPlan()
    if (plan.items.isEmpty()) return emptyList()
    return occurrenceAlerts(plan, "once", atLocal(startDate, startTime, default),
        atLocal(dueDate, dueTime, default), zone)
}

/** 先按实际触发时刻合并，再在最后一次计划提醒后开启一条有限的持续提醒链。 */
internal fun TaskEntity.occurrenceAlerts(
    plan: ReminderPlan, occurrence: String, start: LocalDateTime?, due: LocalDateTime?, zone: ZoneId,
): List<Alert> {
    val events = plan.byTrigger(start, due, zone)
    return events.map { (time, group) ->
        val direct = group.filter { it.minutes == 0 }.map { it.anchor }.toSet()
        val strongest = group.maxBy { it.priority }
        val name = when {
            "start" in direct && "due" in direct -> "开始与截止"
            "start" in direct -> "开始"
            "due" in direct -> "截止"
            strongest.anchor == "fixed" -> "自定义"
            else -> strongest.label()
        }
        Alert(this, name, time, occurrence, strongest.strength,
            if (time == events.lastKey()) plan.intervalMinutes else 0, plan.maxRepeats)
    }
}
