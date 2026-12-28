package cn.jkp.qingji.domain.interaction

import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.ReminderSpec
import java.time.LocalDate
import java.time.LocalDateTime
import org.json.JSONObject

private const val number = """(?:\d{1,6}|[零一二两三四五六七八九十]{1,3}|半)"""
private const val duration = "($number)个?(分钟|小时|天)"
private val offset = Regex("(?:(开始|截止|结束)(?:时间)?(之前|之后|前|后)|(?:相对)?(开始|截止|结束)?(提前|延后|推迟))$duration")
private val ping = Regex("(?:每隔?|隔)$duration")
private val limit = Regex("(?:最多|上限|共)(?:再)?(?:提醒)?($number)次")
private val edge = Regex("(开始|截止|结束)(?:时|时间)?(?=(?:并|和|与|及|、|[，,]|再|也|都|各|提醒|通知|$))")
private val minuteWords = Regex("(?<=[点时])([零一二两三四五六七八九十]{1,3})(?![零一二两三四五六七八九十刻])")
internal fun String.reminderMinutes() = minuteWords.replace(this) {
    quantity(it.value.removePrefix("零").ifBlank { "0" }).toString()
}
private val countWords = Regex("一次|一下|一遍|一回")
private val alertDate = Regex("""\d{4}-\d{2}-\d{2}|今天|明天|后天|明早|明晚|今晚|今早""")
private val social = Regex("晚饭|晚餐|午饭|午餐|早饭|早餐|下班|放学|睡觉")
private val spokenPart = Regex("晚上|下午|中午|上午|早上|今晚|今早|明晚|明早|凌晨|傍晚|晚饭|晚餐|午饭|午餐|早饭|早餐")
private val connectors = Regex(
    "提醒|通知|强|重要|普通|单独|独立|仅|只|设置|加上|添加|新增|改为|改成|改到|换成|设为|时间|请|帮我|给我|那就|" +
        "如果|还没完成|没有完成|未完成|没完成|持续|循环|下班|放学|睡觉|当天|到点|时候|再|并|和|跟|及|与|我|时|各|都|在|也|要|各自|分别|第|次|[，,；;、]"
)
private fun quantity(text:String):Int {
    if ("十" !in text) return hour(text)
    val high = text.substringBefore('十')
    val low = text.substringAfter('十')
    return 10 * (if (high.isBlank()) 1 else hour(high)) + (if (low.isBlank()) 0 else hour(low))
}

private fun minutes(q:String,unit:String):Int {
    if (q=="半") return when (unit) { "小时" -> 30; "天" -> 720; else -> -1 }
    return quantity(q) * when (unit) { "天" -> 1440; "小时" -> 60; else -> 1 }
}

/** 只有整段都是提醒指令时才由本地接管，避免把另一个事项当作当前待办的补充。 */
internal fun planCommand(text:String):Boolean {
    if (!Regex("提醒|通知").containsMatchIn(text) || text.length > 220) return false
    if (listOf(offset,ping,edge,clockText,social).none { it.containsMatchIn(text) }) return false
    return listOf(offset,ping,limit,clockText,spokenPart,alertDate,edge,countWords,connectors)
        .fold(text) { rest,pattern -> pattern.replace(rest,"") }.isEmpty()
}

internal fun relativeSuffix(text: String): Pair<String, String>? {
    val cursor = offset.find(text)?.range?.first ?: return null
    val task = text.take(cursor).trim()
    val request = text.drop(cursor).trim()
    if (task.length<2 || !clockText.containsMatchIn(task) || !planCommand(request)) return null
    return task to request
}

internal fun ReminderPlan.answer() = ReminderAnswer(fields=mapOf("reminderPlan" to encode()))

private fun String.part():String? = when (val word = spokenPart.findAll(this).lastOrNull()?.value) {
    "晚饭","晚餐" -> "晚上"
    "午饭","午餐" -> "中午"
    "早饭","早餐" -> "早上"
    else -> word
}

private fun String.date(now: LocalDateTime): String? = when (val token=alertDate.findAll(this).lastOrNull()?.value) {
    "明天","明早","明晚" -> now.toLocalDate().plusDays(1).toString()
    "今天","今晚","今早" -> now.toLocalDate().toString()
    "后天" -> now.toLocalDate().plusDays(2).toString()
    else -> token
}

private fun String.partStrength(index: Int): String {
    val left = take(index).substringAfterLast('，').substringAfterLast(',').substringAfterLast('；')
    val right = drop(index).substringBefore('，').substringBefore(',').substringBefore('；')
    return (left+right).strength()
}

private fun String.strength(): String = when {
    "强提醒" in this -> "strong"
    "重要" in this -> "important"
    else -> "normal"
}

/** 已确认的时间边界是计算基准，提醒不能反向推导出开始或截止。 */
internal fun spokenPlan(
    item: JSONObject, text: String, now: LocalDateTime, state: JSONObject,
): ReminderAnswer? {
    fun ask(message: String) = ReminderAnswer(pending=state,question=message)
    val command = planCommand(text)
    if (!command && (!state.has("count") || !clockText.containsMatchIn(text))) return null
    val start = item.optString("startDate").isNotBlank()
    val due = item.optString("dueDate").isNotBlank() || item.optString("repeatRule").isNotBlank()
    val previous = item.taskReminders()
    val append = Regex("^(?:请|帮我|给我)*(?:再|也|还要|加上|新增|添加)").containsMatchIn(text)
    val points = mutableListOf<ReminderSpec>()
    val interval = ping.find(text)
    val repeats = limit.find(text)
    var fixed = text
    if (interval!=null) fixed = fixed.replace(interval.value,"")
    if (repeats!=null) fixed = fixed.replace(repeats.value,"")
    for (match in offset.findAll(fixed)) {
        val (edgeA,directionA,edgeB,directionB,n,unit) = match.destructured
        val kind = when (edgeA + edgeB) {
            "开始" -> "start"
            "截止","结束" -> "due"
            else -> if (start && due) return ask("要相对开始还是截止提醒？请一起说明提前或延后多久。")
                else if (start) "start" else "due"
        }
        if (if (kind=="start") !start else !due) return ask("还没有对应时间，请选择具体提醒日期和时刻。")
        val amount = minutes(n,unit)
        if (amount !in 1..525600) return ask("请核对提醒间隔，最长 365 天。")
        val sign = if (directionA.endsWith("前") || directionB=="提前") -1 else 1
        if (item.optString("repeatRule").isBlank() && item.optString(kind+"Time").isNotBlank()) {
            val at = runCatching { LocalDate.parse(item.getString(kind+"Date"))
                .atTime(java.time.LocalTime.parse(item.getString(kind+"Time"))).plusMinutes((amount*sign).toLong())
            }.getOrNull()
            if (at==null || at<=now) return ask("这个提醒时间已经过了。请重新说明提醒时间。")
        }
        points += ReminderSpec(kind,amount*sign,strength=fixed.partStrength(match.range.first))
    }
    fixed = offset.replace(fixed,"")
    for (match in edge.findAll(fixed)) {
        val kind = if (match.groupValues[1]=="开始") "start" else "due"
        if (if (kind=="start") !start else !due) return ask("请先说明对应的开始或截止时间。")
        points += ReminderSpec(kind,strength=fixed.partStrength(match.range.first))
    }
    val clocks = clockText.findAll(fixed).toList()
    val expected = maxOf(state.optInt("count"),if (Regex("各|分别").containsMatchIn(text)) 2 else 0)
    if (expected>clocks.size) {
        state.put("count",expected)
        return ask("请分别告诉我 $expected 个具体提醒时刻，例如 08:00、18:00。")
    }
    var last = 0
    var inherited = state.optString("period").part()?.let { if (it=="晚上" || it=="中午") 18 else 8 }
        ?: item.optString("dueTime").ifBlank { item.optString("startTime") }.substringBefore(':').toIntOrNull()
    var date = state.optString("date").ifBlank { item.optString("dueDate") }.ifBlank { item.optString("startDate") }
    for (match in clocks) {
        val prefix = fixed.substring(last,match.range.first)
        date = prefix.date(now) ?: date
        val rawClock = match.value
        val time = runCatching { resolveClock(match,prefix.part(),
            if (':' in rawClock || '：' in rawClock) null else inherited) }.getOrNull()
            ?: return ask("请核对是上午还是下午，或直接给出 24 小时时间。")
        if (date.isBlank() || prefix.date(now)==null && !state.has("date") &&
            start && due && item.optString("startDate")!=item.optString("dueDate")) {
            if (clocks.size==1 && points.isEmpty()) state.put("time",time.toString())
            else state.put("count",clocks.size)
            return ask("请说明提醒日期和具体时刻。")
        }
        val at = runCatching { LocalDate.parse(date).atTime(time) }.getOrNull() ?: return ask("请核对提醒日期。")
        if (at<=now) return ask("这个提醒时间已经过了。请重新说明日期和提醒时刻。")
        points += ReminderSpec("fixed",at=at.toString(),strength=fixed.partStrength(match.range.first))
        inherited = time.hour
        last = match.range.last+1
    }
    if (points.isEmpty() && interval==null) return null
    val carry = append || points.isEmpty()
    val base = if (points.isEmpty() && previous.items.isEmpty() && !item.has("reminderPlan") &&
        !item.has("startReminder") && !item.has("dueReminder")) ReminderPlan.legacy(start,due) else previous
    val entries = (if (carry) base.items + points else points).distinct()
    if (entries.isEmpty()) return ask("先在哪一天、几点提醒？")
    if (entries.size>32) return ask("每项待办最多设置 32 个提醒。")
    val gap = if (interval!=null) minutes(interval.groupValues[1],interval.groupValues[2])
        else if (carry) previous.intervalMinutes else 0
    val max = repeats?.let { quantity(it.groupValues[1]) } ?: if (carry) previous.maxRepeats else 3
    if (gap !in 0..10080 || interval!=null && gap==0 || max !in 1..30)
        return ask("请核对持续提醒，间隔 1 分钟至 7 天，最多 30 次。")
    return ReminderPlan(entries,gap,max).answer()
}
