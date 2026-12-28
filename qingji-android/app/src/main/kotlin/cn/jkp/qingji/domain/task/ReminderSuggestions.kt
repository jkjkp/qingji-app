package cn.jkp.qingji.domain.task

import java.time.LocalDateTime
import java.time.LocalTime

/** 只在本机统计近期使用过的相对时间，不复用具体日期、提醒强度或连续催办。 */
internal fun reminderSuggestions(
    title: String,
    start: Boolean,
    due: Boolean,
    history: List<ReminderPlan>,
): List<ReminderSpec> {
    if (!start && !due) return emptyList()
    val anchor = if (start) "start" else "due"
    val suggested = when {
        listOf("航班", "飞机", "机场", "高铁", "火车").any(title::contains) -> ReminderSpec(anchor, -120)
        listOf("开会", "会议", "面试", "上课", "预约").any(title::contains) -> ReminderSpec(anchor, -15)
        due && listOf("缴费", "交费", "还款", "续费", "提交", "交报告").any(title::contains) ->
            ReminderSpec("due", -1440)
        else -> null
    }
    val frequent = history.asSequence().flatMap { plan ->
        plan.forSchedule(start, due).items.asSequence()
            .filter { it.anchor != "fixed" && it.minutes != 0 }
            .map { it.copy(strength = "normal") }.distinct()
    }.groupingBy { it }.eachCount().entries.filter { it.value >= 2 }
        .sortedByDescending { it.value }.map { it.key }
    return (listOfNotNull(suggested) + frequent).distinct().take(3)
}

/** 无待办时间时，复用多次选过的钟点，按本地时间推荐今天或明天；不沿用历史日期。 */
internal fun commonFixedReminders(history: List<ReminderPlan>, now: LocalDateTime): List<ReminderSpec> {
    val times = history.asSequence().flatMap { plan ->
        plan.items.asSequence().filter { it.anchor == "fixed" }
            .map { LocalTime.parse(it.at.substringAfter('T')) }.distinct()
    }
    return times.groupingBy { it }.eachCount().entries.filter { it.value >= 2 }
        .sortedByDescending { it.value }.take(3).map { (time, _) ->
            val today = now.toLocalDate().atTime(time)
            val next = if (today > now) today else today.plusDays(1)
            ReminderSpec("fixed", at = next.toString())
        }
}

/** 旧记录保留原有开关。只有首次添加的时间边界才使用默认组合，用户已明确指定的计划优先。 */
internal fun reminderPlanForEditor(
    existing: ReminderPlan?,
    hadStart: Boolean,
    hadDue: Boolean,
    start: Boolean,
    due: Boolean,
    defaults: ReminderPlan,
    selected: ReminderPlan?,
): ReminderPlan {
    if (selected != null) return selected.forSchedule(start, due)
    if (existing == null || (!hadStart && !hadDue && existing.items.isEmpty())) {
        return defaults.forSchedule(start, due)
    }
    val extra = defaults.forSchedule(start && !hadStart, due && !hadDue)
    val preserved = existing.forSchedule(start, due)
    if (extra.items.isEmpty() || preserved.items.any { it.anchor == "fixed" || it.minutes != 0 }) {
        return preserved
    }
    if (preserved.items.isEmpty()) return extra
    return preserved.copy(items = (preserved.items + extra.items).take(32))
}

/** 收起为单点时，保留选中边界的相对规则及全部固定时刻。 */
internal fun ReminderPlan.keepPoint(keepStart: Boolean): ReminderPlan {
    val kept = forSchedule(keepStart, !keepStart)
    return kept.copy(items = kept.items.map {
        if (it.anchor == "start") it.copy(anchor = "due") else it
    })
}

/** 主动把整段收为单点时保留全部相对规则，同一偏移仅保留最高强度。 */
internal fun ReminderPlan.mergeIntoPoint(): ReminderPlan {
    val rules = items.map { if (it.anchor == "start") it.copy(anchor = "due") else it }
        .groupBy { it.copy(strength = "normal") }
        .values.map { collisions -> collisions.maxBy { it.priority } }
    return copy(items = rules)
}
