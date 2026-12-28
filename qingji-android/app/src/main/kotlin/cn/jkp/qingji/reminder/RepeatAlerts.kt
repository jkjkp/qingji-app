package cn.jkp.qingji.reminder

import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.task.RepeatRule
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

internal suspend fun TaskRepository.plan(
    task: TaskEntity, marks: Set<String>, now: Long, zone: ZoneId, default: LocalTime, retained: Set<String>,
    activeRetained: Set<String> = emptySet(),
): List<Alert> {
    if (task.isDeleted || task.completedTime != null) return emptyList()
    val rule = task.repeatRule?.let(RepeatRule::decode) ?: return task.alerts(default, zone)
    val plan = task.alertPlan()
    if (plan.items.isEmpty()) return emptyList()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val count = if (rule.quota == null) 0 else quotaCount(task.id, rule, today, zone)
    return repeatAlerts(task, rule, plan, marks, now, zone, default, retained, activeRetained, count)
}

private fun LocalDate.slotAt(slot: String, default: LocalTime) =
    atTime(if (' ' in slot) LocalTime.parse(slot.substringAfter(' ')) else default)

/** 固定时刻仅对应一个打卡项。按日历匹配，不能因勾选后跳到下一次而重新响铃。 */
private fun RepeatRule.fixedSlot(spec: ReminderSpec, default: LocalTime): String? {
    val fixed = LocalDateTime.parse(spec.at)
    val date = next(fixed.toLocalDate(), emptySet()) ?: return null
    if (quota != null) return "Q:$date"
    val slots = slots(date)
    return slots.firstOrNull { date.slotAt(it, default) >= fixed } ?: slots.lastOrNull()
}

internal fun repeatAlerts(
    task: TaskEntity, rule: RepeatRule, plan: ReminderPlan, marks: Set<String>, now: Long, zone: ZoneId,
    default: LocalTime, retained: Set<String>, activeRetained: Set<String>, count: Int,
): List<Alert> {
    val local = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
    val today = local.toLocalDate()
    val start = atLocal(task.startDate, task.startTime, default)
    val due = atLocal(task.dueDate, task.dueTime, default)
    val advance = if (start != null && due != null && rule.quota == null)
        Duration.between(start, due).coerceAtLeast(Duration.ZERO) else Duration.ZERO
    val fixed = plan.items.filter { it.anchor == "fixed" }.groupBy { rule.fixedSlot(it, default) }
    val relative = plan.items.filter { it.anchor != "fixed" }
    val wanted = mutableMapOf<String, MutableSet<Long>>()
    val quotaFrom = if (rule.quota != null) rule.quotaDate(today, count) ?: return emptyList() else null
    // 配额按实际通知日截断，避免下个周期的提前提醒在本周期达标后响起。
    val resume = quotaFrom?.takeIf { count >= requireNotNull(rule.quota) }?.atStartOfDay()
    val earliest = resume?.atZone(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
    fun include(slot: String, at: Long) {
        if (slot !in marks && at >= earliest) wanted.getOrPut(slot) { mutableSetOf() }.add(at)
    }

    for ((slot, specs) in fixed) {
        if (slot == null || (quotaFrom != null && slot < "Q:$quotaFrom")) continue
        specs.forEach { include(slot, checkNotNull(it.fireTime(null, null, zone))) }
    }

    // 分别从每条规则的反推日期开始，提前数月或跨日延后也只物化接下来两个时刻。
    for (spec in relative) {
        val lead = (if (spec.anchor == "start") advance else Duration.ZERO).minusMinutes(spec.minutes.toLong())
        val from = (resume ?: local).plus(lead).toLocalDate().minusDays(1)
        // 延后跨午夜的闹钟仍属于前一天，不能在投递前用今天的日期裁掉。
        var date = if (quotaFrom == null) rule.next(from, marks) else maxOf(from, resume?.toLocalDate() ?: rule.anchor)
        var future = 0
        while (date != null && future < 2 && (rule.end == null || date <= rule.end)) {
            val slots = if (quotaFrom == null) rule.slots(date) else listOf("Q:$date")
            for (slot in slots) {
                if (slot in marks) continue
                val at = date.slotAt(slot, default).minus(lead).atZone(zone).toInstant().toEpochMilli()
                include(slot, at)
                if (at >= earliest && at > now && ++future == 2) break
            }
            date = if (quotaFrom == null) rule.next(date.plusDays(1), marks) else date.plusDays(1)
        }
    }

    // 保留跨日稍后与尚未结束的持续提醒，重新按当前规则生成并比对，不能复活已改期的旧闹钟。
    for (key in activeRetained) {
        if (!key.startsWith("${task.id}/")) continue
        val parts = key.split('/')
        if (parts.size != 4) continue
        val slot = parts[2]
        val date = runCatching { LocalDate.parse(slot.removePrefix("Q:").take(10)) }.getOrNull() ?: continue
        if (quotaFrom == null && slot !in rule.slots(date)) continue
        if (quotaFrom != null && (slot != "Q:$date" || date < rule.cycle(quotaFrom) || date < rule.anchor ||
                rule.end?.let { date > it } == true)) continue
        include(slot, parts[3].toLongOrNull() ?: continue)
    }
    return wanted.flatMap { (slot, times) ->
        val date = LocalDate.parse(slot.removePrefix("Q:").take(10))
        val end = date.slotAt(slot, default)
        val occurrence = plan.copy(items = relative + fixed[slot].orEmpty())
        task.occurrenceAlerts(occurrence, slot, end.minus(advance), end, zone)
            .filter { it.time in times && (it.time > now || it.key in retained || it.key in activeRetained) }
    }.sortedBy { it.time }
}
