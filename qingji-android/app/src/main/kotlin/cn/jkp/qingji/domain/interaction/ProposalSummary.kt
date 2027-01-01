package cn.jkp.qingji.domain.interaction

import cn.jkp.qingji.domain.task.RepeatRule

import org.json.JSONObject
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

private val labels = listOf(
    "title" to "标题", "note" to "备注", "amount" to "金额（元）", "category" to "类别",
    "type" to "收支", "content" to "内容", "tags" to "标签", "repeatRule" to "重复",
    "startDate" to "开始日期", "startTime" to "开始时间", "dueDate" to "截止日期",
    "dueTime" to "截止时间", "startReminder" to "开始提醒", "dueReminder" to "截止提醒",
    "reminderPlan" to "提醒", "refund" to "退款", "timestamp" to "发生时间",
)

private fun kindName(targetType: String?) = when (targetType) {
    "task" -> "待办"
    "entry" -> "账目"
    "category" -> "类别"
    "tag" -> "标签"
    else -> "想法"
}

/** 完成与恢复共用一个工具。方向来自提案本身，不能用当前完成状态倒推。 */
internal fun JSONObject.proposalAction(tool: String): String? {
    if (tool != "complete_task") return optString("action").ifBlank { null }
    val fields = optJSONObject("after") ?: return null
    return when {
        fields.opt("undone") == true -> "undo_completion"
        !fields.has("undone") || fields.opt("undone") == false -> "complete"
        else -> null
    }
}

internal fun completionHeading(action: String?) = when (action) {
    "undo_completion" -> "恢复待办"
    "complete" -> "完成待办"
    else -> "待办状态"
}

private fun actionName(tool: String) = when (tool) {
    "propose_delete" -> "删除"
    "propose_edit" -> "修改"
    else -> "新增"
}

private fun value(obj: JSONObject, key: String, fallback: LocalTime? = null): String {
    if (key=="reminderPlan") return obj.reminderReview(fallback)
    if (!obj.has(key)) return "无"
    if (key == "timestamp") return Instant.ofEpochMilli(obj.getLong(key))
        .atZone(ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    val text = obj.optString(key)
    if (key == "repeatRule" && text.isNotBlank()) return runCatching {
        RepeatRule.decode(text).description()
    }.getOrDefault("重复规则无法读取")
    if (key=="type") return when (text) { "expense" -> "支出"; "income" -> "收入"; else -> text }
    if (key in setOf("refund","startReminder","dueReminder"))
        return when (text) { "true" -> "是"; "false" -> "否"; else -> text }
    return text.ifEmpty { "无" }
}

/** 名称、备注和正文可含换行、双空格及任意中文标签。字段引用只能来自本机生成的键。 */
internal data class ProposalDetail(val key: String?, val label: String, val text: String) {
    fun json() = JSONObject().put("key",key).put("label",label).put("text",text)
    val line get() = "$label  $text"
}

internal data class ProposalDisplay(val heading: String, val fields: List<ProposalDetail> = emptyList()) {
    val summary get() = (listOf(heading)+fields.map { it.line }).joinToString("\n")
}

internal fun proposalDisplay(
    payloadJson: String, tool: String, targetType: String?, defaultTime: LocalTime? = null,
): ProposalDisplay = runCatching {
    val payload = JSONObject(payloadJson)
    val old = payload.optJSONObject("before") ?: JSONObject()
    val next = payload.optJSONObject("after") ?: JSONObject()
    val kind = kindName(targetType)
    if (tool=="propose_label") {
        val usage = payload.optInt("usage")
        val word = if (targetType=="category") "账目" else "想法"
        val name = next.optString("name")
        return@runCatching when (payload.optString("action")) {
            "create" -> ProposalDisplay("新增$kind",listOf(ProposalDetail("name","名称",name)))
            "rename" -> ProposalDisplay("修改$kind", buildList {
                add(ProposalDetail("name","名称",old.optString("name")+" → "+name))
                if (usage>0) add(ProposalDetail(null,"影响","历史 $usage 笔${word}同步显示新名称"))
            })
            "delete" -> ProposalDisplay("删除$kind", listOf(
                ProposalDetail("name","名称",old.optString("name")),
                ProposalDetail(null,"影响",(if (usage>0) "历史 $usage 笔${word}保留该$kind，" else "")+
                    "从新增选择中隐藏，重新添加同名可恢复")))
            else -> ProposalDisplay("待确认变更")
        }
    }
    if (tool=="propose_edit" && targetType=="entry") {
        require(payload.has("before") && payload.has("after") && old.has("amount"))
        return@runCatching entryDiff(old,next,payload.has("titleReview"))
    }
    val action = actionName(tool)
    val heading = if (tool == "complete_task") completionHeading(payload.proposalAction(tool)) else action + kind
    val flags = payload.opt("draftProtocol") == CURRENT_PROTOCOL && targetType == "task" && !next.has("reminderPlan")
    val times = if (flags) next.booleanReminderTimes(defaultTime) else emptyMap()
    val prior = if (flags && tool == "propose_edit") old.booleanReminderTimes(defaultTime) else emptyMap()
    ProposalDisplay(heading,buildList {
        if (payload.has("period")) add(ProposalDetail(null,"时段",payload.getString("period")+"（未指定时刻）"))
        val pending = targetType == "entry" && next.optBoolean("fxPending")
        val fx = if (targetType == "entry" && !pending) cn.jkp.qingji.domain.ledger.ForeignMoney.from(next) else null
        labels.forEach { (key, label) ->
            if (key=="amount" && pending) {
                addAll(next.pendingQuote())
                return@forEach
            }
            if (key=="amount" && fx != null) {
                add(ProposalDetail("amount", "金额（元）", (if (fx.automatic) "约 " else "") + next.getString("amount")))
                add(ProposalDetail("originalAmount", "原币", fx.originalText))
                add(ProposalDetail(null, if (fx.rate == null) "换算方式" else "汇率", fx.rateText))
                return@forEach
            }
            if (next.has("reminderPlan") && key.endsWith("Reminder")) return@forEach
            if (next.has(key) && (next.optString(key).isNotBlank() || old.optString(key).isNotBlank())) {
                val after = times[key] ?: value(next,key,defaultTime)
                val before = if (action=="修改") prior[key] ?: value(old,key,defaultTime) else after
                add(ProposalDetail(key,label,if (before==after) after else "$before → $after"))
            }
        }
    })
}.getOrDefault(ProposalDisplay("待确认变更"))

private fun JSONObject.pendingQuote() = listOf(
    ProposalDetail("originalAmount","原币",getString("currency")+" "+getString("originalAmount")),
    ProposalDetail(null,"汇率","暂未获取，尚未折算人民币"),
)

fun proposalSummary(payloadJson: String, tool: String, targetType: String?): String =
    proposalDisplay(payloadJson,tool,targetType).summary

/** 变化比较基于原值，格式化到分钟只影响展示。旧卡继续使用当时落盘的摘要。 */
private fun entryDiff(old: JSONObject, next: JSONObject, fill: Boolean) =
    ProposalDisplay(if (fill) "补齐账目标题" else "修改账目", buildList {
    val context = listOf("timestamp","type","amount").filter { old.has(it) }.map {
        if (it=="amount") "¥"+old.optString(it) else value(old,it)
    }
    fun field(o: JSONObject,k: String) = when {
        o.isNull(k) || o.optString(k).isBlank() -> "未填写"
        k=="amount" -> "¥"+o.getString(k)
        k=="note" || k=="title" || k=="category" -> o.getString(k).replace("\n"," ")
        else -> value(o,k)
    }
    val changed = labels.filter { (key,_) -> next.has(key) && old.optString(key)!=next.optString(key) }
    if (fill && next.optString("title").isBlank()) add(ProposalDetail("title","标题","待补充，请编辑后选择"))
    else changed.forEach { (key,label) ->
        add(ProposalDetail(key,if (key=="amount") "金额" else label,field(old,key)+" → "+field(next,key)))
    }
    if (next.optBoolean("fxPending")) addAll(next.pendingQuote())
    else cn.jkp.qingji.domain.ledger.ForeignMoney.from(next)?.let { fx ->
        add(ProposalDetail("originalAmount","原币",fx.originalText))
        add(ProposalDetail(null,if (fx.rate==null) "换算方式" else "汇率",fx.rateText))
    }
    if (context.isNotEmpty()) add(ProposalDetail(null,"原账目",context.joinToString(" · ")))
    if (fill && old.optString("note").isNotBlank()) add(ProposalDetail("note","备注",field(old,"note")))
    if (!fill && changed.none { it.first=="title" } && old.optString("title").isNotBlank())
        add(ProposalDetail(null,"事项",field(old,"title")))
})
