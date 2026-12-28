package cn.jkp.qingji.domain.interaction

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.json.JSONObject

private val dates = Regex("""\d{4}-\d{2}-\d{2}|今天|明天|后天|昨天|今[晚早]|明[晚早]|次日|翌日|第二天""")
private val start = Regex("开始|起始|最早|以后|之后|[点时分半刻0-9]后|不早于|才能")
private val due = Regex("截止|截至|结束|最晚|之前|以前|[点时分半刻0-9]前|不晚于")
private val range = Regex("到|至|[-~—–～]|截止|截至|结束")
private val amountLater = Regex("""(\d{1,4}|十[一二]?|[一二两三四五六七八九半])个?(分钟|小时)后""")
private val exceptions = Regex("每|星期|周|《|》|[?？]|为什么|几点|怎么|提前.*提醒|推迟.*提醒")
private val syntax = Regex(
    "请|帮我|把|从|不早于|不晚于|不是|还是|改成|改为|改到|调整到|设置|设为|时间|起始|开始|截止|截至|结束|最早|最晚|" +
        "提醒我?|以后|之后|之前|以前|[到至在于为是后前从,，；;:：~—–～-]"
)

private fun endpointDate(token: String?, base: LocalDate, today: LocalDate): LocalDate = when (token) {
    null -> base
    "今天", "今晚", "今早" -> today
    "明天", "明晚", "明早" -> today.plusDays(1)
    "后天" -> today.plusDays(2)
    "昨天" -> today.minusDays(1)
    "次日", "翌日", "第二天" -> base.plusDays(1)
    else -> LocalDate.parse(token)
}

private fun JSONObject.dateOf(key: String) = optString(key + "Date").takeIf(String::isNotBlank)?.let(LocalDate::parse)
private fun JSONObject.hourOf(key: String) = optString(key + "Time").takeIf(String::isNotBlank)?.let(LocalTime::parse)?.hour
private val needPeriod = DraftPatch(question = "请补充是上午还是下午，或直接给出 24 小时时间。")
private val invalid = DraftPatch(question = "请检查日期和时刻。")
private val past = DraftPatch(question = "这个时间已经过了，想改到哪一天、几点？")
private val conflict = DraftPatch(question = "请确认开始和截止时间，跨天时请注明第二天。")

internal fun resolveClock(match: MatchResult, period: String?, inherited: Int?): LocalTime? {
    val raw = hour(match.groupValues[1])
    val minute = when (val text = match.groupValues[2]) {
        "" -> 0
        "半" -> 30
        "一刻" -> 15
        "三刻" -> 45
        else -> text.toInt()
    }
    val am = period in setOf("上午","早上","今早","明早","凌晨")
    val pm = period in setOf("下午","傍晚","晚上","今晚","明晚","中午")
    require(!(am && raw > 12 || pm && raw == 0))
    val hr = when {
        period == "凌晨" && raw == 12 -> 0
        raw !in 1..11 -> raw
        pm -> raw + 12
        am || match.value.contains(':') || match.value.contains('：') -> raw
        inherited == null -> return null
        inherited >= 12 -> raw + 12
        else -> raw
    }
    return LocalTime.of(hr, minute)
}

private fun LocalDateTime.fields(role: String) =
    mapOf(role + "Date" to toLocalDate().toString(), role + "Time" to toLocalTime().toString())

/**
 * 仅补充已定位草稿时要求整句都是时间指令。首次建单可读取正文中的时间依据，
 * 但只有角色可判定的时点、区间或明确改口才覆盖候选值。
 */
internal fun taskTimePatch(
    text: String, current: JSONObject, now: LocalDateTime, hint: String?, creating: Boolean = false,
): DraftPatch? {
    if (exceptions.containsMatchIn(text)) return null
    val hasStart = current.optString("startDate").isNotBlank()
    val hasDue = current.optString("dueDate").isNotBlank()
    val defaultRole = if (hasStart && !hasDue) "start" else "due"
    val duration = if (creating) amountLater.find(text) else amountLater.matchEntire(text)
    if (duration != null) {
        if (creating && clockText.containsMatchIn(amountLater.replace(text, ""))) return null
        val (number, unit) = duration.destructured
        val minutes = if (number == "半" && unit == "小时") 30 else hour(number) * if (unit == "小时") 60 else 1
        if (minutes <= 0) return invalid
        return DraftPatch(now.withSecond(0).withNano(0).plusMinutes(minutes.toLong()).fields(defaultRole))
    }
    val clocks = clockText.findAll(text).take(3).toList()
    val days = dates.findAll(text).take(3).toList()
    if (!creating) {
        val rest = dates.replace(dayPart.replace(clockText.replace(text, ""), ""), "")
        if (syntax.replace(rest, "").isNotEmpty()) return null
    }
    if (clocks.isEmpty() && days.size == 2 && (
            range.containsMatchIn(text.substring(days[0].range.last + 1, days[1].range.first)) ||
            (start.containsMatchIn(text) && due.containsMatchIn(text)))) {
        return safeTime {
            val from = endpointDate(days[0].value, now.toLocalDate(), now.toLocalDate())
            val to = endpointDate(days[1].value, from, now.toLocalDate())
            when {
                from < now.toLocalDate() -> past
                to < from -> conflict
                else -> DraftPatch(mapOf("startDate" to from.toString(), "dueDate" to to.toString()))
            }
        }
    }
    val lower = start.containsMatchIn(text)
    val upper = due.containsMatchIn(text)
    if (creating && clocks.isEmpty() && days.size == 1 && !(lower && upper)) {
        // 仅日期不采用模型填入的时刻。明确要求在模糊时段提醒时，继续让单时点解析询问用户。
        if ("提醒" in text && dayPart.containsMatchIn(text)) return null
        return safeTime {
            val date = endpointDate(days.single().value, now.toLocalDate(), now.toLocalDate())
            val field = if (lower) "startDate" else "dueDate"
            if (date < now.toLocalDate()) past else DraftPatch(mapOf(field to date.toString()))
        }
    }
    if (clocks.isEmpty() || clocks.size > 2 || days.size > 2) return null
    if (creating && days.isEmpty() && Regex("月|号|[0-9]日|[0-9]/").containsMatchIn(text)) return null
    val second = clocks.getOrNull(1)
    val between = if (second == null) "" else text.substring(clocks.first().range.last+1, second.range.first)
    // “三点到公司，七点买菜”里的“到”是动作，不能拼成时间段。
    val link = dates.replace(dayPart.replace(between, ""), "")
    val joins = range.containsMatchIn(link) && syntax.replace(link, "").isEmpty()
    val correction = second != null && text.startsWith("不是")
    val same = second == null && lower && upper && Regex("都是|均为|同时|同一").containsMatchIn(text)
    if (second == null && lower && upper && !same) return null
    val repeated = second != null && (lower || upper) && !correction &&
        hour(clocks.first().groupValues[1]) == hour(second.groupValues[1]) &&
        clocks.first().groupValues[2] == second.groupValues[2] &&
        dayPart.findAll(text).count() < 2 && days.size < 2 && !joins
    val paired = second != null && !correction && !repeated
    if ("还是" in text) return DraftPatch(question = "想选哪个时间？")
    if (paired && !joins && !(lower && upper)) return null
    if (!paired && hasStart && hasDue && !lower && !upper)
        return DraftPatch(question = "要改开始时间，还是截止时间？")
    if (!paired && !correction && !lower && !upper) {
        if (!creating || days.size != 1 || "提前" in text || "推迟" in text) return null
        val date = days.single().value
        val part = dayPart.findAll(text).singleOrNull()?.value.orEmpty()
        val spoken = date + part.takeUnless { it == date }.orEmpty() + clocks.single().value
        return draftPatch("task",JSONObject(),spoken,now)
    }
    val role = when {
        paired || lower -> "start"
        upper -> "due"
        else -> defaultRole
    }
    return safeTime {
        val first = if (correction) requireNotNull(second) else clocks.first()
        val prefix = text.take(first.range.first)
        val today = now.toLocalDate()
        val fallback = current.dateOf(role) ?: current.dateOf(defaultRole)
            ?: hint?.substringBefore(" ")?.let(LocalDate::parse) ?: today
        val date = dates.findAll(prefix).lastOrNull()?.value ?: days.singleOrNull()?.takeIf { !paired }?.value
        val day = endpointDate(date, fallback, today)
        val part = dayPart.findAll(prefix).lastOrNull()?.value ?: hint?.substringAfter(" ")
        val time = resolveClock(first, part, current.hourOf(role) ?: current.hourOf(defaultRole))
            ?: return@safeTime needPeriod
        val from = day.atTime(time)
        if (from <= now) return@safeTime past
        val fields = from.fields(role)
        if (same) return@safeTime DraftPatch(fields + from.fields("due"))
        if (!paired) return@safeTime DraftPatch(fields)
        val endDay = endpointDate(dates.find(between)?.value, day, today)
        val endTime = resolveClock(requireNotNull(second), dayPart.find(between)?.value,
            if (days.any { it.range.first > first.range.last }) null else time.hour) ?: return@safeTime needPeriod
        val end = endDay.atTime(endTime)
        if (end < from) conflict else DraftPatch(fields + end.fields("due"))
    }
}

private inline fun safeTime(block: () -> DraftPatch): DraftPatch = try {
    block()
} catch (_: java.time.DateTimeException) {
    invalid
} catch (_: IllegalArgumentException) {
    invalid
}
