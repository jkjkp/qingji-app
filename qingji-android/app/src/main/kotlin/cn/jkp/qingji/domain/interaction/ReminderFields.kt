package cn.jkp.qingji.domain.interaction

import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import cn.jkp.qingji.domain.task.TaskSchedule
import org.json.JSONObject
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun JSONObject.taskReminders(): ReminderPlan =
    optString("reminderPlan").takeIf { it.isNotBlank() }?.let { ReminderPlan.decode(it) }
        ?: ReminderPlan.legacy(optBoolean("startReminder"),optBoolean("dueReminder"))

private val clockFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
private val ReminderSpec.level get() = when (strength) {
    "important" -> "重要"
    "strong" -> "强提醒"
    else -> "普通"
}

private fun ReminderPlan.withRepeats(list: String) =
    if (intervalMinutes == 0) list else "$list，未完成每 $intervalMinutes 分钟再提醒一次，最多 $maxRepeats 次"

internal fun ReminderPlan.reviewText(): String {
    if (items.isEmpty()) return "不提醒"
    return withRepeats(items.joinToString("、") { "${it.label()}（${it.level}）" })
}

private fun JSONObject.triggers(plan: ReminderPlan, fallback: LocalTime?, zone: ZoneId): Map<Long, List<ReminderSpec>> {
    if (plan.items.isEmpty() || optString("repeatRule").isNotBlank()) return emptyMap()
    val schedule = TaskSchedule.parse(optString("startDate"), optString("startTime"),
        optString("dueDate"), optString("dueTime"))
    val start = (schedule.startTime ?: fallback)?.let { schedule.startDate?.atTime(it) }
    val due = (schedule.dueTime ?: fallback)?.let { schedule.dueDate?.atTime(it) }
    return plan.byTrigger(start, due, zone)
}

/** 老式开关仍可分别引用。已知时刻按实际排期展示，同刻保留两个字段但只列一次时刻。 */
internal fun JSONObject.booleanReminderTimes(fallback: LocalTime?): Map<String, String> {
    if (has("reminderPlan") || !optBoolean("startReminder") && !optBoolean("dueReminder")) return emptyMap()
    val zone = ZoneId.systemDefault()
    val groups = triggers(taskReminders(), fallback, zone)
    return buildMap {
        for ((instant, group) in groups) {
            val time = clockFormat.format(Instant.ofEpochMilli(instant).atZone(zone))
            group.forEachIndexed { index, spec ->
                put(spec.anchor + "Reminder", if (index == 0) "$time（${spec.level}）" else "与开始提醒同刻合并")
            }
        }
    }
}

/** 预览复用排期的触发分组。没有默认时刻或没有唯一打卡日时保留原规则。 */
internal fun JSONObject.reminderReview(fallback: LocalTime?): String {
    val plan = taskReminders()
    val zone = ZoneId.systemDefault()
    val groups = triggers(plan, fallback, zone)
    if (groups.isEmpty()) return plan.reviewText()
    val displayed = groups.values.flatten().toSet()
    val labels = buildList {
        for ((instant, group) in groups) {
            val time = clockFormat.format(Instant.ofEpochMilli(instant).atZone(zone))
            val level = group.maxBy { it.priority }.level
            val details = when {
                group.size > 1 -> {
                    val rules = group.joinToString("、") {
                        val name = if (it.anchor == "fixed") "指定时刻" else it.label()
                        "$name·${it.level}"
                    }
                    "$rules，同刻合并为$level"
                }
                group.single().anchor == "fixed" -> level
                else -> "${group.single().label()}，$level"
            }
            add("$time（$details）")
        }
        for (spec in plan.items) {
            if (spec !in displayed) add("${spec.label()}（${spec.level}）")
        }
    }
    return plan.withRepeats(labels.joinToString("、"))
}
