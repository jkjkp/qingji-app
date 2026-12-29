package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.proposalDisplay
import cn.jkp.qingji.domain.interaction.proposalAction
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.Touch
import org.json.JSONObject

private val names = mapOf(
    "title" to "标题", "note" to "备注", "startDate" to "开始日期", "startTime" to "开始时间",
    "dueDate" to "截止日期", "dueTime" to "截止时间", "startReminder" to "开始提醒", "dueReminder" to "截止提醒",
    "reminderPlan" to "提醒", "repeatRule" to "重复规则", "content" to "内容", "tags" to "标签", "category" to "类别",
    "amount" to "金额", "occurred" to "发生时间", "name" to "名称", "type" to "收支", "refund" to "退款",
)
internal fun draftLabel(key: String) = names[key] ?: "原值"

private fun origin(source: String, messageId: Long?) = JSONObject().put("source", source).put("messageId",messageId)

internal fun JSONObject.seedOrigins(args: JSONObject, input: SessionMessage?, origins: Map<String,String>) {
    val after = getJSONObject("after")
    val before = getJSONObject("before")
    val facts = JSONObject()
    for (key in names.keys) {
        if (!after.has(key)) continue
        val text = after.optString(key)
        val source = origins[key] ?: when {
            !args.has(key) && before.has(key) -> "context"
            !args.has(key) && (key.endsWith("Reminder") || key=="reminderPlan") -> "default"
            text.isNotBlank() && input?.content?.contains(text)==true -> "user"
            else -> "model"
        }
        facts.put(key,origin(source,input?.id))
    }
    put("fieldOrigins",facts).put("sourceMessageId",input?.id)
}

internal fun JSONObject.trackChanges(
    old: JSONObject, fields: Map<String,String>, source: String, sourceMessageId: Long?,
    origins: Map<String,String>, card: SessionInteraction? = null, evidence: JSONObject? = null,
): String {
    val next = getJSONObject("after")
    val facts = optJSONObject("fieldOrigins") ?: JSONObject()
    val changes = mutableListOf<String>()
    fun update(key: String, from: String) {
        val fact = evidence?.optJSONObject(key) ?: origin(from,sourceMessageId)
        if (card!=null) fact.put("interactionId",card.id).put("revision",card.revision+1)
            .put("operation",when { key !in fields -> "derived"; fields[key]=="" -> "clear"; else -> "set" })
        facts.put(key,fact)
        if (card!=null && key=="occurred") facts.put("timestamp",fact)
    }
    for (key in names.keys) {
        val explicit = key in fields
        val clearedTagIds = key == "tags" && explicit && !old.has("tags") &&
            (old.optJSONArray("tagIds")?.length() ?: 0) > 0
        if (!clearedTagIds && next.optString(key) == old.optString(key)) {
            if (explicit && source == "manual") update(key,source)
            continue
        }
        val from = if (explicit) origins[key] ?: source else "default"
        require(from != "manual" || source == "manual") { "手动修改需要在卡片中操作。" }
        val prior = facts.optJSONObject(key)?.optString("source")
        val cascade = !explicit && when {
            key.endsWith("Reminder") && "reminderPlan" in fields -> source in setOf("user","manual")
            key=="reminderPlan" -> source=="manual" || source=="user" &&
                fields.keys.any { it.endsWith("Date") || it.endsWith("Reminder") }
            key.endsWith("Reminder") -> {
                val date = key.removeSuffix("Reminder")+"Date"
                val field = if (date in fields) date else "repeatRule"
                field in fields && (origins[field] ?: source) in setOf("user","manual")
            }
            key.endsWith("Time") || key.endsWith("Date") -> source == "manual" ||
                (key.endsWith("Time") && fields[key.removeSuffix("Time")+"Date"] == "" &&
                    (origins[key.removeSuffix("Time")+"Date"] ?: source) == "user")
            else -> false
        }
        require(cascade || prior != "manual" || from in setOf("manual","user")) {
            "请明确指定要修改的${draftLabel(key)}，已保留手动编辑的值。"
        }
        update(key,from)
        if (key.endsWith("Reminder") && next.has("reminderPlan")) continue
        val raw = next.optString(key)
        val value = when {
            raw.isBlank() -> "已清空"
            key=="reminderPlan" -> "改为 " + cn.jkp.qingji.domain.task.ReminderPlan.decode(raw).summary()
            key.endsWith("Reminder") || key == "refund" -> if (next.optBoolean(key)) "已开启" else "已关闭"
            key == "type" -> if (raw == "income") "改为收入" else "改为支出"
            else -> "改为 " + raw.take(32) + if (raw.length>32) "…" else ""
        }
        changes += draftLabel(key) + value
    }
    put("fieldOrigins",facts)
    if (changes.isEmpty()) return "内容未变，和之前一样。"
    val suffix = if (changes.size>4) "等 ${changes.size} 项" else ""
    return changes.take(4).joinToString("，") + suffix + "。确认后才会保存。"
}

internal fun SessionTransaction.draftFeedback(card: SessionInteraction, turnId: Long?, text: String, now: Long) {
    insert(SessionMessage(conversationId=state.id,turnId=turnId,seq=0,role="assistant",kind="execution_result",
        content=text, status="complete",replyToMessageId=card.messageId,interactionId=card.id,createTime=now,updateTime=now))
    record(Touch(now,now))
}

/** 同一张卡的摘要和版本一起发布。修改项不因在数组中的位置而改变所指项目。 */
internal fun SessionTransaction.refreshDraftSummary(rows: List<SessionProposal>, now: Long) {
    val batch = requireNotNull(rows.first().batchId)
    require(rows.all { it.batchId==batch })
    val card = state.interactions.values.single { it.batchId==batch && it.decisionStatus==DecisionStatus.Pending }
    val changes = rows.associateBy { it.id }.toMutableMap()
    val definition = JSONObject(card.definition)
    val items = definition.getJSONArray("items")
    for (i in 0 until items.length()) {
        val item = items.getJSONObject(i)
        val row = changes.remove(item.getLong("proposalId")) ?: continue
        if (item.optString("tool")!=row.tool) {
            require(items.length()==1)
            definition.put("operation",row.tool)
            item.put("tool",row.tool).put("targetType",row.targetType)
        }
        item.reviewSnapshot(row)
    }
    require(changes.isEmpty()) { "原卡项目已经变化，请重新核对。" }
    if (card.draftSuspended) definition.remove("suspended")
    record(card.copy(definition=definition.toString(),revision=card.revision+1,updatedTime=now))
}


internal fun JSONObject.reviewSnapshot(row: SessionProposal): JSONObject {
    val display = proposalDisplay(row.payload,row.tool,row.targetType)
    val payload = JSONObject(row.payload)
    if (row.tool == "complete_task") put("action", payload.proposalAction(row.tool))
    if (payload.opt("draftProtocol")==3)
        put("reviewFields",org.json.JSONArray(display.fields.map { it.json() }))
    return put("summary", display.summary)
}
