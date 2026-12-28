package cn.jkp.qingji.domain.task

import java.time.LocalDateTime
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** 固定时间按本机当地时钟解释。相对值使用有符号分钟，负数提前。 */
data class ReminderSpec(
    val anchor: String,
    val minutes: Int = 0,
    val at: String = "",
    val strength: String = "normal",
) {
    init {
        require(strength in strengths) { "请选择普通、重要或强提醒" }
        require(anchor in setOf("start", "due", "fixed")) { "请选择提醒对应的时间" }
        if (anchor == "fixed") {
            require(minutes == 0 && at.length == 16 && runCatching { LocalDateTime.parse(at).toString() == at }.getOrDefault(false)) {
                "请填写完整的提醒日期和时间，精确到分钟"
            }
        } else {
            require(at.isEmpty() && minutes in -525600..525600) { "提前或延后时间不能超过 365 天" }
        }
    }

    val priority get() = strengths.indexOf(strength)

    /** 排期、编辑预览和对话确认共用本地时刻偏移及夏令时解析。 */
    internal fun fireTime(start: LocalDateTime?, due: LocalDateTime?, zone: ZoneId): Long? {
        val base = when (anchor) {
            "start" -> start
            "due" -> due
            else -> LocalDateTime.parse(at)
        } ?: return null
        return base.plusMinutes(minutes.toLong()).atZone(zone).toInstant().toEpochMilli()
    }

    fun label(): String {
        if (anchor == "fixed") return at.replace('T', ' ')
        val name = if (anchor == "start") "开始" else "截止"
        return if (minutes == 0) "${name}时"
        else name + (if (minutes < 0) "前 " else "后 ") + durationLabel(kotlin.math.abs(minutes))
    }

    internal fun json(): JSONObject = JSONObject().put("anchor", anchor).put("minutes", minutes)
        .put("at", at).put("strength", strength)

    companion object {
        private val strengths = listOf("normal", "important", "strong")
    }
}

private fun durationLabel(minutes: Int) = when {
    minutes % 1440 == 0 -> "${minutes / 1440} 天"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "$minutes 分钟"
}

/** 未指定方案的旧记录按开关解释。显式空列表表示关闭全部，不能在改期时恢复默认值。 */
data class ReminderPlan(
    val items: List<ReminderSpec> = emptyList(),
    val intervalMinutes: Int = 0,
    val maxRepeats: Int = 3,
) {
    init {
        require(items.size <= 32) { "每项待办最多添加 32 个提醒" }
        require(intervalMinutes in 0..10080) { "持续提醒间隔不能超过 7 天" }
        require(maxRepeats in 1..30) { "持续提醒次数需在 1 到 30 之间" }
    }

    val startReminder get() = items.any { it.anchor == "start" && it.minutes == 0 }
    val dueReminder get() = items.any { it.anchor == "due" && it.minutes == 0 }

    internal fun byTrigger(
        start: LocalDateTime?, due: LocalDateTime?, zone: ZoneId,
    ): java.util.SortedMap<Long, out List<ReminderSpec>> {
        val events = sortedMapOf<Long, MutableList<ReminderSpec>>()
        for (spec in items) {
            val time = spec.fireTime(start, due, zone) ?: continue
            events.getOrPut(time) { mutableListOf() }.add(spec)
        }
        return events
    }

    fun forSchedule(start: Boolean, due: Boolean): ReminderPlan {
        val kept = items.filter { it.anchor == "fixed" || it.anchor == "start" && start || it.anchor == "due" && due }
        return if (kept.isEmpty()) ReminderPlan() else copy(items = kept)
    }

    /** 保存待办与导入备份共用同一套校验，避免写入没有对应打卡日的提醒。 */
    internal fun validateFor(start: Boolean, due: Boolean, repeat: RepeatRule?) {
        require(forSchedule(start, due || repeat != null).items == items) { "请先设置对应的开始或截止时间" }
        require(items.isNotEmpty() || intervalMinutes == 0) { "持续提醒需要先添加提醒时间" }
        if (repeat == null) return
        // 固定提醒绑定当日或之后的首个打卡日。结束日之前也可能已没有匹配的重复日。
        for (item in items) if (item.anchor == "fixed") {
            val date = LocalDateTime.parse(item.at).toLocalDate()
            require(repeat.next(date, emptySet()) != null) { "指定提醒已超过最后一个重复日，请调整提醒日期" }
        }
    }

    fun summary(): String {
        if (items.isEmpty()) return "不提醒"
        val labels = if (items.size <= 2) items.joinToString("、") { it.label() } else "共 ${items.size} 次提醒"
        return if (intervalMinutes > 0) "$labels · 持续提醒" else labels
    }

    fun encode(): String {
        val array = JSONArray()
        items.forEach { array.put(it.json()) }
        return JSONObject().put("items", array).put("intervalMinutes", intervalMinutes).put("maxRepeats", maxRepeats).toString()
    }

    companion object {
        fun legacy(start: Boolean, due: Boolean) = ReminderPlan(buildList {
            if (start) add(ReminderSpec("start", strength = "strong"))
            if (due) add(ReminderSpec("due", strength = "strong"))
        })

        fun decode(raw: String): ReminderPlan {
            try {
                val obj = JSONObject(raw)
                val list = obj.getJSONArray("items")
                require(list.length() <= 32) { "每项待办最多添加 32 个提醒" }
                val items = List(list.length()) { index ->
                    val row = list.getJSONObject(index)
                    ReminderSpec(row.getString("anchor"), row.integer("minutes", 0), row.optString("at"),
                        row.optString("strength", "normal"))
                }
                return ReminderPlan(items, obj.integer("intervalMinutes", 0), obj.integer("maxRepeats", 3))
            } catch (e: org.json.JSONException) {
                throw IllegalArgumentException("提醒格式无效，请重新设置", e)
            }
        }

        private fun JSONObject.integer(key: String, fallback: Int): Int {
            if (!has(key)) return fallback
            return requireNotNull(get(key).toString().toIntOrNull()) { "提醒时间和次数须为整数" }
        }
    }
}
