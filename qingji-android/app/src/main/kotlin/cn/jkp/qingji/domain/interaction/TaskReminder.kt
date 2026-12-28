package cn.jkp.qingji.domain.interaction

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.json.JSONObject
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec

private val meal = Regex("(?:吃)?(晚饭|晚餐|午饭|午餐|中饭|早饭|早餐|下班|放学|睡觉)(?:的?时候|时间|时|前|后)?(?:再|请|帮我|给我|记得)*(?:提醒|通知)(?:一下)?我?")
private val simpleReminder = Regex("(?:请|帮我|给我|麻烦|我想|我要|请你|给它|给这条|再|就)*(?:设置|加|设|添加|开启|打开)?(?:一个|个)?提醒(?:我|一下)?")
private val noteAssignment = Regex("^(?:添加|新增|写入|加个|给我加个)?备注|(?:备注中|备注里|备注上)(?:添加|写上)")
private val clockReminder = Regex("^(?:(?:今天|明天|后天|明晚|今晚|晚上|下午|上午|早上|中午|傍晚|明早)*)[0-9一二两三四五六七八九十:：点时分半刻]+(?:再)?(?:提醒|通知)我?$")
private val relativeDay = Regex("""\d{4}-\d{2}-\d{2}|今天|明天|后天|明早|明晚|今晚|今早""")
private val disable = Regex("(?:不需要|不必|不用|不要|取消|关掉|关闭|不)(?:再)?提醒")
private val disableOnly = Regex("^(?:那就|那|请|帮我|这次|先|还是)*(?:不需要|不必|不用|不要|取消|关掉|关闭|不)(?:再)?(?:开始|截止)?提醒(?:我|了|吧)*$")
private val rejection = Regex("不是|不改|别改|不设|不要改|不能改|不当|不想|不动|保留|只要|单独|独立|不需要改")
private val separation = Regex("[，,；;。]+")
private const val limits = "可以单独指定提醒时间，也可以按开始或截止提醒。"

private fun String.clean() = filterNot(Char::isWhitespace).trimEnd('。','!','！').reminderMinutes()

internal fun fixesReminderNote(raw: String): Boolean {
    val text = raw.clean()
    return "备注" in text && "提醒" in text &&
        Regex("(?:不是|不要|不想|别|没让|并非|不应该|不需要).{0,14}(?:备注|写进)").containsMatchIn(text) &&
        Regex("(?:设置|设个|开启|打开|要求|是让你|要的是|是要|我要).{0,6}提醒").containsMatchIn(text)
}

internal fun reminderOnly(raw: String): Boolean {
    val text=raw.clean()
    return fixesReminderNote(text) || meal.matches(text) || simpleReminder.matches(text) || planCommand(text)
}

internal fun reminderSwitchOff(raw:String) = disableOnly.matches(raw.clean())

internal fun reminderNoteOnly(raw: String) = meal.matches(raw.clean()) || raw.clean() in setOf("提醒","设置提醒")

/** 拆开可执行时间和单独的提醒诉求。只接受明确分隔、落在句尾的提醒子句。 */
internal fun separateReminder(raw:String): Pair<String,String>? {
    val text=raw.trim().trimEnd('。','!','！')
    if ("提醒" !in text && "通知" !in text || "备注" in text) return null
    if (planCommand(text.clean())) return null
    for (separator in separation.findAll(text)) {
        val request = text.substring(separator.range.last+1).clean()
        val earlier = text.take(separator.range.first).trim()
        val beforeAlert = request.substringBefore("提醒").substringBefore("通知")
        if (Regex("(?:开始|截止|结束)[，,；;]").containsMatchIn(beforeAlert)) continue
        if (meal.matches(request) || planCommand(request)) return earlier to request
    }
    return relativeSuffix(text.clean())
}

/** 只携带会话内的待回答信息。没有明确的边界时，时刻不得写到待办中。 */
internal data class ReminderAnswer(
    val fields: Map<String,String> = emptyMap(),
    val pending: JSONObject? = null,
    val question: String = "",
    val options: List<String> = emptyList(),
)

internal fun reminderAnswer(
    item: JSONObject, raw: String, now: LocalDateTime, previous: JSONObject? = null,
): ReminderAnswer? {
    val original = raw.clean()
    val scheduled = item.optString("startDate").isNotEmpty() || item.optString("dueDate").isNotEmpty()
    val text = if (scheduled) original.removePrefix("设置为") else original
    val correction=fixesReminderNote(text)
    val phrase=meal.matchEntire(text)
    val separateClock = clockReminder.matches(text) || planCommand(text)
    if (previous==null && !correction && phrase==null && !simpleReminder.matches(text) &&
        !disableOnly.matches(text) && !separateClock) return null
    if (!correction && noteAssignment.containsMatchIn(text)) return null
    if (previous!=null && !correction && Regex("^(?:清空|修改|去掉)?(?:标题|备注|内容)").containsMatchIn(text)) return null
    val state=JSONObject(previous?.toString() ?: "{}")
    val context = phrase ?: if (correction) meal.matchEntire(item.optString("note").clean()) else null
    if (context!=null) state.put("period",context.groupValues[1])
    val period = state.optString("period")
    val start = item.optString("startTime")
    val due = item.optString("dueTime")
    fun ask(question:String, options:List<String> = emptyList()) =
        ReminderAnswer(pending=state,question=question,options=options)
    if (item.has("completed")) return ask("这项待办已完成。")
    if (Regex("是否|为什么|是不是|怎么|需要改吗|[吗?？]").containsMatchIn(text))
        return ask(limits + "时间还没有改。你想按哪个时间提醒？")
    if (!correction && (disableOnly.matches(text) || disable.containsMatchIn(text))) {
        val specific = if ("开始" in text && "截止" !in text) "start" else if ("截止" in text && "开始" !in text) "due" else null
        if (specific==null) return ReminderPlan().answer()
        return ReminderAnswer(fields=mapOf(specific+"Reminder" to "false"))
    }
    val lower = "开始" in text || "起始" in text
    val upper = "截止" in text || "截至" in text || "结束" in text
    val boundaryTime = (lower || upper) && clockText.containsMatchIn(text) && !Regex("提前|延后|[前后]\\d").containsMatchIn(text)
    if (!boundaryTime && !correction) spokenPlan(item,text,now,state)?.let { return it }
    if (lower && upper || !correction && rejection.containsMatchIn(text) && !Regex("单独|独立").containsMatchIn(text))
        return ask(limits + "时间还没改。你想用哪个时间，还是不需要提醒？")
    val role=when {
        lower -> "start"
        upper -> "due"
        else -> state.optString("edge")
    }
    if (role.isNotBlank()) state.put("edge",role)
    val clocks=clockText.findAll(text).take(2).toList()
    val dates=relativeDay.findAll(text).take(2).toList()
    if (clocks.size>1 || dates.size>1 || Regex("周|星期|每|提前|推迟|小时|分钟后|半天|之后|之前").containsMatchIn(text))
        return ask(limits + "请说明具体提醒日期、时刻或提前和延后的时长。")
    val day=when (val token=dates.singleOrNull()?.value) {
        "明天","明早","明晚" -> now.toLocalDate().plusDays(1)
        "今天","今晚","今早" -> now.toLocalDate()
        "后天" -> now.toLocalDate().plusDays(2)
        null -> null
        else -> runCatching { LocalDate.parse(token) }.getOrNull() ?: return ask("请核对提醒日期。")
    }
    if (day!=null) state.put("date",day.toString())
    val match=clocks.singleOrNull()
    if (match!=null) {
        state.remove("time")
        val hint = dayPart.find(text)?.value ?: if (':' in match.value || '：' in match.value) null else when (period) {
            "晚饭","晚餐" -> "晚上"
            "早饭","早餐" -> "早上"
            else -> null
        }
        val time=runCatching { resolveClock(match,hint,null) }.getOrNull()
            ?: return ask("请核对提醒时刻，可以直接输入 24 小时制时间。")
        state.put("time",time.toString())
    } else if (Regex("[0-9]").containsMatchIn(text) && dates.isEmpty()) {
        return ask("请说清几点几分，可以直接输入 24 小时制时间。")
    }
    val time=state.optString("time")
    if (time.isBlank()) {
        val prefix=if (period.isBlank()) "" else period+"时"
        return ask(prefix + "想几点收到提醒？" + limits)
    }
    if (role.isBlank() && !state.has("date") && item.optString("startDate").isNotBlank() &&
        item.optString("dueDate").isNotBlank() && item.optString("startDate")!=item.optString("dueDate"))
        return ask("想在哪一天的 $time 收到提醒？")
    val date = state.optString("date").ifBlank { item.optString(role+"Date") }
        .ifBlank { item.optString("startDate") }.ifBlank { item.optString("dueDate") }
    if (date.isBlank()) return ask("想在哪一天的 $time 收到提醒？" + limits)
    val at=LocalDate.parse(date).atTime(LocalTime.parse(time))
    if (at<=now) {
        state.remove("time")
        return ask("这个时间已经过了。请重新说明日期和提醒时刻。")
    }
    if (role.isBlank()) {
        return ReminderPlan(listOf(ReminderSpec("fixed",at=at.toString()))).answer()
    }
    val paired = if (role=="start") "due" else "start"
    val otherDate=item.optString(paired+"Date")
    val otherTime=if (paired=="start") start else due
    if (otherDate.isNotBlank()) {
        val other=LocalDate.parse(otherDate).atTime(if (otherTime.isNotBlank()) LocalTime.parse(otherTime)
            else if (paired=="start") LocalTime.MIN else LocalTime.MAX)
        if (role=="start" && at>other || role=="due" && at<other)
            return ask("截止时间不能早于开始时间。你想怎么调整？")
    }
    return ReminderAnswer(fields=mapOf(role+"Date" to date,role+"Time" to time,
        "reminderPlan" to ReminderPlan(listOf(ReminderSpec(role))).encode()))
}
