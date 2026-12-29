package cn.jkp.qingji.domain.interaction

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONObject

internal fun localNow(millis: Long): LocalDateTime =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime()

private val verifyRecord = Regex(
    """(?>请|帮我|再|你|刚才|刚刚|这条|那条|真的|到底|确定|确认|已经|是不是|有没有|有没|查一下|看一下|核实一下|还|我|一下|现在|的|把|它|时间|是|为什么|为|待办|账目|想法|记录|提醒|添加|保存|修改|设置|设好|设|成功|好|了|吗|没|呢|嘛|么|呀|啊|多少|几点|什么时候|在哪里|在哪|怎么|看到|找到|看不到|找不到|打开|开启|开|生效|通知|到|会|收到|[，。？！?!\s])+"""
)
internal fun isVerification(text: String) = text.length <= 64 && text.any(Char::isLetter) &&
    verifyRecord.matches(text) &&
    Regex("确定|真的|有没有|[吗没呢？?]|在哪|几点|什么时候|找不到|看不到|核实").containsMatchIn(text)

internal data class DraftPatch(
    val fields: Map<String, String> = emptyMap(),
    val question: String? = null,
    val hint: String? = null,
    val options: List<String> = emptyList(),
    val reminderProgress: String? = null,
)

internal val dayPart = Regex("今晚|今早|明晚|明早|晚上|早上|上午|下午|中午|凌晨|傍晚")
private val day = Regex("今天|明天|后天|昨天|今晚|今早|明晚|明早")
private val hourText = """(?:\d{1,2}|十[一二]?|[一二两三四五六七八九])"""
internal val clockText = Regex("""($hourText)(?:点|时|[:：])(\d{1,2}|半|一刻|三刻)?分?""")
private val shift = Regex("""(提前|推迟|延后)(半小时|\d+分钟?|\d+小时)""")
private val prefix = Regex("^(?>请|帮我|把|时间|提醒时间|截止时间|设置为|设置成|设置|改成|改为|改到|调到|设为|设成|是|在|提醒我|提醒)+")
private val off = Regex("(?:不用|不要|关闭|取消|关掉)(?:再)?(?:开始|截止)?提醒(?:我)?")
private val pm = setOf("今晚","明晚","晚上","下午","傍晚")
private fun date(text: String, today: LocalDate) = when (day.find(text)?.value) {
    "明天","明早","明晚" -> today.plusDays(1)
    "后天" -> today.plusDays(2)
    "昨天" -> today.minusDays(1)
    null -> null
    else -> today
}

internal fun initialPeriod(text: String, now: LocalDateTime): String? {
    val period = dayPart.findAll(text).singleOrNull()?.value ?: return null
    if (clockText.containsMatchIn(text) || Regex("每|周|星期|月|号|[0-9]日|以前|过去").containsMatchIn(text)) return null
    return "${date(text, now.toLocalDate()) ?: now.toLocalDate()} $period"
}

/** 只作用于首次生成的单条短句，不重写用户在确认卡中编辑过的内容。 */
internal fun normalizeNewTask(input: String, draft: JSONObject, now: LocalDateTime) {
    val raw = input.trim().trimEnd('。','！','!')
    if (raw.length !in 2..64 || Regex("""[，,。；;？！?!「」《》“”"\n]|每|周|星期|月|号|[0-9]日|开始|截止|之前|之后|提前|推迟|备注|标题|顺便|然后|提醒|待办""")
            .containsMatchIn(raw)) return
    val dayToken = day.find(raw)?.takeIf { it.range.first==0 }?.value.orEmpty()
    val rest = raw.removePrefix(dayToken).trimStart()
    val part = dayPart.find(rest)?.takeIf { it.range.first==0 }?.value.orEmpty()
    val tail = rest.removePrefix(part).trimStart()
    val clock = clockText.find(tail)?.takeIf { it.range.first==0 }?.value.orEmpty()
    val title = tail.removePrefix(clock).trim()
    if (title.length<2 || dayPart.containsMatchIn(title) || day.containsMatchIn(title) ||
        clockText.containsMatchIn(title) || title.startsWith("到") || title.startsWith("至")) return
    val timed = title!=raw
    if (timed) {
        if (clock.isNotBlank() && simpleTime(raw)==null) return
        listOf("dueDate","dueTime","startDate","startTime","startReminder","dueReminder").forEach(draft::remove)
        val spoken = date(raw,now.toLocalDate())
        if (spoken!=null || clock.isNotBlank()) draft.put("dueDate",(spoken ?: now.toLocalDate()).toString())
    }
    val original = draft.optString("title")
    // 保留“回宿舍”等动作语境，避免把指令前缀恢复成标题。
    if (timed || (original.length>=2 && title.endsWith(original) &&
            Regex("^(回|去|到|从|在|下班|放学|出门|路过)").containsMatchIn(title))) draft.put("title",title)
    val note = draft.optString("note").trim().trimEnd('。')
    if (note in setOf(title,raw,draft.optString("title")) ||
        (timed && note.isNotEmpty() && note==raw.removeSuffix(title).trim())) draft.remove("note")
}

/** 只解析新增待办中单一的相对日期和简单时刻，区间、重复和绝对日期交给原校验链。 */
internal fun simpleTime(text: String): String? {
    if (Regex("每|周|星期|月|号|[0-9]日|[-/]|到|开始|截止|提前|推迟|之前|以后|小时|分钟后").containsMatchIn(text)) return null
    val clocks = clockText.findAll(text).toList()
    if (clocks.size > 1 || day.findAll(text).count()>1 || dayPart.findAll(text).count()>1) return null
    val clock = clocks.singleOrNull()?.value.orEmpty()
    val part = dayPart.find(text)?.value.orEmpty()
    val date = day.find(text)?.value.orEmpty().takeUnless { it==part }.orEmpty()
    if (clock.isEmpty() && (part.isEmpty() || "提醒" !in text)) return null
    return date + part + clock + if ("提醒" in text) "提醒" else ""
}

internal fun hour(value: String) = value.toIntOrNull() ?: when (value) {
    "两" -> 2
    "十" -> 10
    "十一" -> 11
    "十二" -> 12
    else -> "零一二三四五六七八九".indexOf(value)
}

internal fun draftPatch(
    kind: String, current: JSONObject, input: String, now: LocalDateTime, hint: String? = null,
): DraftPatch? {
    val text = input.replace(Regex("""[\s。！!]+"""), "")
    fun field(key: String, value: String) = DraftPatch(mapOf(key to value))
    fieldCorrections(kind,current,input,now,hint)?.let { return it }
    val renamed = Regex("""(标题|内容|备注|分类|类别)(?:改成|改为|是|换成|为)(.+)""").matchEntire(input.trim())
    if (renamed != null) {
        val key = when (renamed.groupValues[1]) {
            "标题" -> "title"
            "内容" -> "content"
            "备注" -> "note"
            else -> "category"
        }
        if (key in when (kind) {
                "entry" -> setOf("category","title","note")
                "task" -> setOf("title","note")
                else -> setOf("title","content")
            }) return field(key, renamed.groupValues[2].trim())
    }
    if (kind == "entry") {
        val amount = Regex("""(?:金额)?(?:不是[\d.]+元?[，,]?是?|改为|改成|是|为)?(\d+(?:\.\d{1,2})?)元?(?:[，,]?不是[\d.]+元?)?""").matchEntire(text)
        if (amount != null) return field("amount", amount.groupValues[1])
    }
    if (kind == "entry" || kind == "idea") {
        val occurrence = Regex("(?:改为|改成|改到)?(昨天|今天|明天)的?").matchEntire(text) ?: return null
        val at = localNow(current.optLong("timestamp",0)).toLocalTime().withSecond(0).withNano(0)
        return field("occurred", date(occurrence.value, now.toLocalDate())!!.atTime(at).toString())
    }
    if (kind != "task") return null
    if (off.matches(text)) return DraftPatch(when {
        "开始" in text -> mapOf("startReminder" to "false")
        "截止" in text -> mapOf("dueReminder" to "false")
        current.has("reminderPlan") -> mapOf("reminderPlan" to cn.jkp.qingji.domain.task.ReminderPlan().encode())
        else -> mapOf("dueReminder" to "false", "startReminder" to "false")
    })
    val restricted = current.optString("repeatRule").isNotBlank() || current.has("completed")
    val restrictedReply = DraftPatch(question = "这条待办已完成或有重复规则，请在详情中调整。")
    taskTimePatch(text, current, now, hint)?.let { return if (restricted) restrictedReply else it }
    val raw = text.replace(prefix, "").removeSuffix("提醒我").removeSuffix("提醒").removeSuffix("的")
    val calendar = Regex("""^\d{4}-\d\d-\d\d""").find(raw)?.value
    val bare = raw.removePrefix(calendar.orEmpty())
    val part = dayPart.find(bare)?.value
    val explicitDate = if (calendar==null) date(bare,now.toLocalDate()) else
        runCatching { LocalDate.parse(calendar) }.getOrNull() ?: return DraftPatch(question="请检查日期。")
    if (clockText.findAll(bare).count()>1 || dayPart.findAll(bare).count()>1 || day.findAll(bare).count()>1) return null
    val time = clockText.find(bare)
    val delta = shift.matchEntire(bare)
    if (delta == null && ((bare.isEmpty() && calendar==null) || day.replace(dayPart.replace(clockText.replace(bare,""),""),"").isNotEmpty())) return null
    if (restricted) return restrictedReply
    val startOnly = current.optString("startDate").isNotEmpty() && current.optString("dueDate").isBlank()
    val target = if (startOnly && "截止" !in text) "start" else "due"
    val oldDate = current.optString(target+"Date").takeIf { it.isNotBlank() }?.let(LocalDate::parse)
    val oldTime = current.optString(target+"Time").takeIf { it.isNotBlank() }?.let(LocalTime::parse)
    val dayHint = hint?.substringBefore(" ")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val targetDate = explicitDate ?: oldDate ?: dayHint ?: now.toLocalDate()
    val invalid = DraftPatch(question = "请给一个有效的日期和时间，例如明天 09:50。")
    val past = DraftPatch(question = "这个时间已经过了，想改到哪一天、几点？")
    val next = when {
        delta != null -> {
            if (oldTime == null) return DraftPatch(question = "还没有具体时间，想改到几点？")
            val duration = delta.groupValues[2]
            val minutes = if (duration == "半小时") 30L else
                (duration.takeWhile(Char::isDigit).toLongOrNull()?.takeIf { it <= 9999 } ?: return invalid) *
                    if ("小时" in duration) 60 else 1
            targetDate.atTime(oldTime).plusMinutes(if ("提前" in bare) -minutes else minutes)
        }
        time != null || (part != null && oldTime != null) -> {
            val h = time?.let { hour(it.groupValues[1]) } ?: oldTime!!.hour % 12
            val m = when (val raw = time?.groupValues?.get(2)) {
                null -> oldTime!!.minute
                "" -> 0
                "半" -> 30
                "一刻" -> 15
                "三刻" -> 45
                else -> raw.toInt()
            }
            if (h !in 0..23 || m !in 0..59) return invalid
            val fullySpecified = time != null && (h > 12 || h == 0 || time.value.contains(Regex("[:：]")))
            val period = part ?: if (oldTime != null) {
                if (oldTime.hour >= 12) "下午" else "上午"
            } else hint?.substringAfter(" ")
            if (part != null && ((part in pm && h==0) || (part in setOf("早上","上午","凌晨","明早","今早") && h>12))) return invalid
            val hour = when {
                fullySpecified && part == null -> h
                period in pm && h in 1..11 -> h + 12
                period == "凌晨" && h == 12 -> 0
                else -> h
            }
            val at = targetDate.atTime(hour,m)
            if (!fullySpecified && period == null && h in 1..11) {
                val later = at.plusHours(12)
                val options = (if (explicitDate==null && oldDate==null) listOf(at,later,at.plusDays(1)) else listOf(at,later)).filter { it > now }.map { "${it.toLocalDate()} ${it.toLocalTime()}" }
                if (options.size >= 2) return DraftPatch(question = "想设在哪个时间？", options = options)
                if (at <= now) return past
            }
            at
        }
        part != null -> {
            val hours = when (part) {
                "下午" -> listOf("14:00","15:00","16:00")
                "中午" -> listOf("12:00","12:30","13:00")
                "凌晨" -> listOf("01:00","02:00","03:00")
                in pm -> listOf("19:00","20:00","21:00")
                else -> listOf("07:00","08:00","09:00")
            }
            return DraftPatch(question = "具体几点提醒？也可以直接输入时间。", hint = "$targetDate $part",
                options = hours.filter { targetDate.atTime(LocalTime.parse(it)) > now })
        }
        explicitDate != null && oldTime == null -> return if (targetDate < now.toLocalDate()) past
            else field(target+"Date", targetDate.toString()).copy(hint = hint?.let { "$targetDate ${it.substringAfter(" ")}" })
        else -> targetDate.atTime(oldTime ?: return invalid)
    }
    if (next <= now) return past
    return DraftPatch(buildMap {
        put(target+"Date",next.toLocalDate().toString())
        put(target+"Time",next.toLocalTime().toString())
        if ("提醒" in text) put(target+"Reminder","true")
    })
}

internal fun answerTime(text: String, hint: String?, original: String): String {
    val time = if (text in setOf("晚上","上午","下午","早上") && hint==null) {
        text + clockText.find(original)?.value.orEmpty()
    } else text
    return time + if ("提醒" in original && "提醒" !in time) "提醒" else ""
}
