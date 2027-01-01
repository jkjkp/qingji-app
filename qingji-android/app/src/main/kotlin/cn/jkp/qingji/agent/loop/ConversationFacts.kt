package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.reviewSelection

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.InteractionType
import org.json.JSONArray
import org.json.JSONObject

/** 只投影业务字段。原工具批次、执行键、撤销令牌和旧 explicit 都不属于可复用的操作参数。 */
private val fieldNames = arrayOf(
    "title", "note", "startDate", "startTime", "dueDate", "dueTime", "startReminder", "dueReminder",
    "reminderPlan", "repeatRule", "name", "newName", "content", "amount", "type", "category",
    "currency", "originalAmount", "actualCny", "exchangeRate", "fxPending", "fxProvider", "rateDate", "quoteDay",
    "refund", "tags", "tagIds", "timestamp", "occurred", "completed", "slot", "undone",
)

private fun JSONObject.fields(): JSONObject = only(*fieldNames).also { out ->
    val plan = opt("reminderPlan")
    if (plan is String && plan.isNotBlank()) {
        runCatching { JSONObject(plan) }.getOrNull()?.let { out.put("reminderPlan",it) }
    }
}

private fun JSONObject.origins(): JSONObject {
    val facts = JSONObject()
    val sources = optJSONObject("fieldOrigins") ?: return facts
    for (key in fieldNames) {
        val source = sources.optJSONObject(key) ?: continue
        val cause = source.only("source", "messageId", "targetId", "version", "revision")
        val operation = source.optString("operation")
        if (operation in setOf("set","clear","derived")) cause.put("operation",operation)
        facts.put(key,cause)
    }
    return facts
}

private fun SessionInteraction.identity() = JSONObject()
    .put("interactionId", id).put("messageId", messageId).put("revision", revision)
    .put("decision", decisionStatus).put("execution", executionStatus)
    .put("responseMessageId", responseMessageId).put("answeredAt",answeredTime).put("resolvedAt",resolvedTime)

private fun ConversationMemory.withSubject(card: SessionInteraction, data: JSONObject? = null): JSONObject {
    val id = subject(card,data)
    val fact = card.identity().put("subject",id)
    if (id!=null) inputGroup(id).takeIf { it.size>1 }?.let { fact.put("mergedInputIds",JSONArray(it)) }
    return fact
}

internal fun ConversationMemory.questionFact(card: SessionInteraction): JSONObject {
    val definition = JSONObject(card.definition)
    val event = card.response?.let { JSONObject(it) }
        ?.only("type", "interaction_id", "revision", "source", "option_id", "value", "text", "answer", "status", "action", "category_id","targets")
    val options = definition.optJSONArray("options")
    val labels = options?.let {
        JSONArray(List(it.length()) { i ->
            it.optJSONObject(i)?.only("id", "label", "value", "action", "category_id","targets") ?: it.optString(i)
        })
    }
    return withSubject(card).put("question",definition.opt("question"))
        .put("options",labels).put("response",event)
        .put("basisMessageIds",questionBasis(card).takeIf { it.isNotEmpty() }?.let { JSONArray(it) })
}

internal fun ConversationMemory.operation(card: SessionInteraction, row: SessionProposal): JSONObject {
    val data = JSONObject(row.payload)
    val saved = data.optJSONObject("saved")
    val completed = row.status == "done"
    val fields = if (completed && saved != null) saved else data.optJSONObject("after")
    val before = data.optJSONObject("before")
    val selection = if (!resumed && card.decisionStatus=="pending") params.reviewSelection(card) else null
    return withSubject(card,data).put("proposalId", row.id)
        .put("reviewSelected",selection?.contains(row.id))
        .put("operation", row.tool).put("action",data.opt("action")).put("kind", row.targetType)
        .put("targetId", row.targetId).put("targetVersion", data.opt("targetVersion") ?: before?.opt("version"))
        .put("version", saved?.opt("version") ?: before?.opt("version"))
        .put("fields", fields?.fields()).put("fieldOrigins", data.origins())
        .put("status",row.status).put("period",data.opt("period")).put("suspended",card.draftSuspended)
        .put("saved", completed && row.tool != "propose_delete" && data.optString("action") != "delete")
        .put("executed",completed || row.status=="undone").put("resolvedAt",row.resolvedTime)
        .put("errorCode",row.errorCode).put("reminderUnresolved",data.has("pendingReminder"))
}

/** 搜索命中仍需保留来源指针，不能从旧操作推断当前记录仍存在。 */
internal fun ConversationMemory.factsAt(messageId: Long): List<JSONObject> {
    val row = previous(messageId) ?: return emptyList()
    return cardFor(row).flatMap { card ->
        when {
            question(card) -> listOf(questionFact(card))
            card.type == InteractionType.Proposal -> rows(card).map { operation(card, it) }
            else -> emptyList()
        }
    }
}
