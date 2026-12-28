package cn.jkp.qingji.domain.interaction

import java.time.LocalDateTime
import org.json.JSONObject

private val roles = listOf("start","due")
private val mute = Regex(
    "(?:开始|截止)?(?:不用|无需|不要|不必|不需要|关闭|取消|关掉|别|不)再?(?:开始|截止)?的?提醒" +
        "|(?:开始|截止)?提醒(?:关闭|关掉|取消)"
)
private val looseDate = Regex("""[0-9一二三四五六七八九十两]+[年月号日]|周|星期|礼拜|天后|今天|明天|后天|今晚|明晚|明早|今早|[0-9][-/][0-9]""")
private val recurring = Regex("每(?:个)?(?:日|天|早|晚|周|星期|礼拜|月|年|工作日|星期天|隔|上午|下午)|天天|工作日都|重复|循环")
private val once = Regex("(?:不用|无需|不要|不必|不需要|关闭|取消|别|不|不是)再?(?:重复|循环|每天|每周|每月|每年)|只(?:这|有这|提醒)?一次")
private val boundary = Regex("[点时分半刻0-9][前后]|开始|最早|最晚|起始|截止|之前|之后|以前|以后")

private fun String.compact() = filterNot { it.isWhitespace() }
private fun String.scheduleText() = mute.replace(once.replace(this, ""), "")

private fun String.disabled(role: String): Boolean {
    val other = if (role == "start") "截止" else "开始"
    return mute.findAll(this).any { other !in it.value }
}

/** 只读取用户原话和发送时刻，提案中的时间和授权不参与推导。 */
private fun spokenTime(text: String, now: LocalDateTime): DraftPatch? {
    val schedule = text.scheduleText()
    return taskTimePatch(schedule, JSONObject(), now, null, creating = true)
        ?: simpleTime(schedule)?.let { draftPatch("task", JSONObject(), it, now) }
}

internal fun spokenTaskFields(input: String, now: LocalDateTime): Map<String,String> {
    val text = input.compact()
    val fields = spokenTime(separateReminder(input)?.first?.compact() ?: text,now)?.fields.orEmpty()
    val explicitDate = looseDate.containsMatchIn(text) || Regex("(分钟|小时)后").containsMatchIn(text)
    return buildMap {
        for ((key,value) in fields) {
            if (key.endsWith("Date") && !explicitDate) continue
            put(key,value)
        }
        for (role in roles) if (text.disabled(role)) put(role+"Reminder","false")
    }
}

/** 只有明确要求关闭才覆盖默认提醒。重复待办没有单独的截止日期，提醒归到截止端。 */
private fun setReminders(text: String, draft: JSONObject) {
    for (role in roles) {
        val key = role + "Reminder"
        val active = draft.optString(role+"Date").isNotBlank() ||
            (role=="due" && draft.optString("repeatRule").isNotBlank())
        if (active && text.disabled(role)) draft.put(key,false) else draft.remove(key)
    }
}

/** 限定一个明确的跑腿事项。原句中的条件不能被模型的概括替代。 */
internal fun conditionalErrand(input: String): Pair<String,String>? {
    if (input.length !in 6..96) return null
    val parts = input.trim().split('，',',',limit=2)
    if (parts.size!=2) return null
    val title = parts[0].trim().replace(Regex("^(今天|明天|后天)?(早上|上午|下午|晚上|明早|今晚|明晚)? *"),"")
    val condition = parts[1].trim()
    if (!Regex("(去|到|回)[一-鿿a-zA-Z0-9 .·-]{1,24}(取|拿|领|带|还|送|交)[一-鿿a-zA-Z0-9 ]{1,14}").matches(title)) return null
    if (Regex("[？?；;]|是否|吗|不|别|或者|还是|可能|取消|改|如果|建议|另外|然后|记账|顺便|再帮|同时|再买|提醒我|再记|再去.+[取拿带送交]").containsMatchIn(input)) return null
    if (clockText.findAll(condition).count()!=2 || !Regex("(之后|以后|后|最早|才能)").containsMatchIn(condition)) return null
    return title to condition
}

/** 仅对本次新建的单条待办调用。修改已保存的内容时不能用本轮原话清空历史字段。 */
internal fun normalizeTaskTime(input: String, draft: JSONObject, now: LocalDateTime): DraftPatch? {
    val parts = separateReminder(input)
    val request = parts?.second
    val schedule = parts?.first ?: input
    if (request == null) {
        if ("提醒" !in input && "通知" !in input || mute.containsMatchIn(input)) draft.remove("reminderPlan")
        if (draft.has("reminderPlan")) {
            draft.put("explicit",false)
            val explicit = draft.taskReminders()
            val hasTime = clockText.containsMatchIn(input)
            val independent = Regex("独立提醒|单独提醒|只提醒|只设提醒|不设截止|不安排时间").containsMatchIn(input)
            val noSchedule = roles.none { draft.optString(it+"Date").isNotBlank() } && !boundary.containsMatchIn(input)
            if ((independent || noSchedule) && explicit.items.isNotEmpty() &&
                explicit.items.all { it.anchor=="fixed" } && draft.optString("repeatRule").isBlank()) {
                for (role in roles) for (suffix in listOf("Date","Time","Reminder")) draft.remove(role+suffix)
                if (!hasTime && Regex("早饭|早上|午饭|中午|晚饭|下午|晚上|下班|放学|睡觉").containsMatchIn(input)) {
                    draft.remove("reminderPlan")
                    val state = JSONObject()
                    spokenTime(input.compact(),now)?.fields?.get("dueDate")?.let { state.put("date",it) }
                    return DraftPatch(question="想在哪一天、几点收到提醒？",reminderProgress=state.toString())
                }
                return null
            }
        }
        return normalizeSchedule(schedule,draft,now)
    }
    draft.remove("reminderPlan")
    draft.put("explicit",false)
    if (draft.optString("note").compact()==request) draft.remove("note")
    normalizeSchedule(schedule,draft,now)?.let { return it }
    val context = JSONObject()
    if (draft.optString("dueDate").isNotBlank() && draft.optString("dueTime").isBlank() &&
        !Regex("截止|截至|最晚|结束|之前|以前|交|提交").containsMatchIn(schedule) &&
        !Regex("提前|延后|推迟|截止").containsMatchIn(request)) {
        context.put("date",draft.remove("dueDate"))
        draft.remove("dueReminder")
    }
    val answer = reminderAnswer(draft,request,now,context)
    if (answer==null || answer.pending!=null) return DraftPatch(
        question=answer?.question ?: "想几点收到提醒？",reminderProgress=(answer?.pending ?: context).toString()
    )
    answer.fields.forEach { (key,value) -> draft.put(key, if (key.endsWith("Reminder")) value.toBooleanStrict() else value) }
    return null
}

private fun normalizeSchedule(input: String, draft: JSONObject, now: LocalDateTime): DraftPatch? {
    val text = input.compact()
    val repeat = recurring.containsMatchIn(text) && !once.containsMatchIn(text)
    if (draft.optString("repeatRule").isNotBlank()) {
        if (repeat) {
            setReminders(text,draft)
            return null
        }
        // 虚构的周期设置不能跳过时刻校验，也不能沿用模型给出的自动提交标志。
        draft.remove("repeatRule")
        draft.put("explicit",false)
    } else if (repeat) {
        draft.put("explicit",false)
        return DraftPatch(question="请核对重复周期和首次日期。")
    }
    val orphan = roles.any { draft.optString(it+"Date").isBlank() && draft.optString(it+"Time").isNotBlank() }
    if (!boundary.containsMatchIn(text)) normalizeNewTask(input, draft, now)
    val period = initialPeriod(input, now)
    val result = spokenTime(text,now)
    if (orphan && result==null && period==null) {
        draft.put("explicit",false)
        return DraftPatch(question="时刻缺少日期，请核对时间。")
    }
    if (result?.question != null) {
        // 澄清状态不得残留模型自行选择的时刻或授权。
        listOf("startTime", "dueTime", "startReminder", "dueReminder").forEach(draft::remove)
        draft.put("explicit", false)
        return result
    }
    if (result != null) {
        for (role in roles) {
            for (part in listOf("Date","Time","Reminder")) draft.remove(role + part)
        }
        result.fields.forEach { (key,value) ->
            draft.put(key, if (key.endsWith("Reminder")) value.toBooleanStrict() else value)
        }
        if (draft.has("startDate") && !draft.has("dueDate")) {
            conditionalErrand(input)?.let { (name,condition) ->
                draft.put("title",name).put("note",condition).put("explicit",false)
            }
            val clause = input.substringAfter('，', input.substringAfter(',', "")).trim()
            if (draft.optString("note").isBlank() && clockText.findAll(clause).count() > 1) draft.put("note", clause)
        }
    } else {
        // 无明确角色或无法可靠换算的模型时间需要审阅，不能当作用户的授权。
        val dated = looseDate.containsMatchIn(text)
        val timed = clockText.containsMatchIn(text) || "小时" in text || "分钟" in text || "半天" in text
        if (timed || dated || period != null) draft.put("explicit",false)
        if (period != null || !timed) {
            for (role in roles) {
                draft.remove(role + "Time")
                if (!dated) draft.remove(role + "Date")
                else if (period != null && draft.has(role + "Date")) draft.put(role + "Date", period.substringBefore(" "))
            }
        }
    }
    setReminders(text,draft)
    return null
}
