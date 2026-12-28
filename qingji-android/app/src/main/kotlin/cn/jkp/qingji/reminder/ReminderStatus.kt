package cn.jkp.qingji.reminder

import android.content.Context
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.task.TaskEntity
import cn.jkp.qingji.data.task.TaskRepository
import cn.jkp.qingji.domain.time.SystemTimeProvider
import java.io.IOException
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import org.json.JSONObject

internal enum class ReminderAction(val label: String) {
    Notify("开启通知"), Channel("开启通知"), Exact("检查提醒"), Retry("重试排期")
}

internal data class DeliveryReport(val text: String, val action: ReminderAction? = null)

private fun JSONObject.taskForReport(id: Long): TaskEntity {
    fun field(key: String) = optString(key).ifBlank { null }
    return TaskEntity(id = id, title = optString("title"), createTime = 0, updateTime = 0,
        startDate = field("startDate"), startTime = field("startTime"), dueDate = field("dueDate"),
        dueTime = field("dueTime"), startReminder = optBoolean("startReminder"), dueReminder = optBoolean("dueReminder"),
        reminderPlan = field("reminderPlan"), repeatRule = field("repeatRule"))
}

internal suspend fun Context.reminderStatus(id: Long, record: JSONObject): String = reminderReport(id,record).text

internal suspend fun Context.reminderReport(id: Long, record: JSONObject): DeliveryReport {
    val task = record.taskForReport(id)
    val plan = task.alertPlan()
    if (plan.items.isEmpty()) return DeliveryReport("")
    if (record.has("completed")) return DeliveryReport("已完成的待办不再提醒。")
    val prefs = try { alertStore.data.first() } catch (_: IOException) { return DeliveryReport("暂时无法核实排期。",ReminderAction.Retry) }
    val now = SystemTimeProvider.nowMillis()
    val zone = ZoneId.systemDefault()
    val saved = prefs[scheduledAlerts].orEmpty()
    val default = prefs[defaultTime] ?: "09:00"
    val next = if (task.repeatRule == null) null else {
        val repo = TaskRepository(QingjiDatabase.getInstance(this))
        val marks = repo.completions().first().filter { it.taskId == id }.map { it.slot }.toSet()
        repo.plan(task, marks, now, zone, LocalTime.parse(default), saved).filter { it.time > now }
    }
    return deliveryReport(id, record, reminderHealth(plan.items.any { it.strength == "normal" }),
        saved, prefs[alarmError] == true, default, now, zone, next)
}

/** 核对与实际排期相同的键，不把已登记描述为手机已响铃。 */
internal fun deliveryReport(
    id: Long, record: JSONObject, health: ReminderHealth, scheduled: Set<String>,
    failed: Boolean, defaultHour: String, now: Long, zone: ZoneId, repeat: List<Alert>? = null,
): DeliveryReport {
    val task = record.taskForReport(id)
    val points = if (task.repeatRule == null) task.alerts(LocalTime.parse(defaultHour), zone) else repeat.orEmpty()
    val missing = points.any { it.time > now && it.key !in scheduled }
    val text = buildList {
        if (task.repeatRule != null && repeat == null) add("重复提醒的下次排期待核实")
        else if (task.repeatRule != null && points.isEmpty()) add("没有待排期的重复提醒")
        else if (points.size > 3 || task.repeatRule != null) {
            val pending = points.filter { it.time > now }
            val total = pending.count { it.key in scheduled }
            if (pending.isNotEmpty()) {
                val prefix = if (task.repeatRule != null) "近期" else ""
                add("${prefix}${pending.size} 次提醒中 $total 次已登记排期")
                if (missing && failed) add("部分排期未确认，系统调度异常")
            }
            if (points.size > pending.size) add("${points.size - pending.size} 次提醒时间已过，无法确认是否送达")
        } else for (point in points) {
            val whenLocal = Instant.ofEpochMilli(point.time).atZone(zone).toLocalDateTime()
            val hour = if (task.reminderPlan == null) whenLocal.toLocalTime().toString() else whenLocal.toString().replace('T',' ')
            val concise = task.reminderPlan == null && points.size == 1 &&
                (point.kind == "开始" && task.startTime != null || point.kind == "截止" && task.dueTime != null)
            val whenText = if (concise) "" else "${point.kind} $hour "
            add(when {
                point.time <= now -> "${whenText}提醒时间已过，无法确认是否送达"
                point.key in scheduled -> "${whenText}已登记排期"
                failed -> "${whenText}排期未确认，系统调度异常"
                else -> "${whenText}暂未确认排期"
            })
        }
        if (!health.notifications) add("系统通知已关闭，无法通知")
        else if (!health.channel) add("待办提醒渠道已关闭，无法通知")
        if (!health.exact) add("未允许精确闹钟，可能延迟")
        if (!health.fullScreen && points.any { it.strength == "strong" }) add("未允许全屏提醒，将使用通知")
    }.joinToString("。",postfix="。")
    return DeliveryReport(text,when {
        !health.notifications -> ReminderAction.Notify
        !health.channel -> ReminderAction.Channel
        !health.exact -> ReminderAction.Exact
        missing -> ReminderAction.Retry
        else -> null
    })
}
