package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import org.json.JSONObject

internal suspend fun SessionTransaction.reviseDraft(
    row: SessionProposal, fields: Map<String,String>, records: BusinessRecords,
    interactions: InteractionRepository, now: Long, source: String = "manual",
): String? {
    val card = state.interactions.values.single { it.batchId == row.batchId }
    val draft = state.requireDraft(card)
    val (changed,feedback) = draft.revised(row,fields,records,now,source,card.messageId,emptyMap())
    record(changed)
    interactions.refreshSummary(this,changed)
    if (feedback != null) draftFeedback(card,row.turnId,feedback,now)
    return feedback
}

internal data class DraftRevision(val row: SessionProposal, val feedback: String?)

/** 只准备内存中的候选，整张卡校验通过前不产生任何会话事件。 */
internal suspend fun PendingDraft.revised(
    row: SessionProposal, fields: Map<String,String>, records: BusinessRecords, now: Long,
    source: String, sourceMessageId: Long?, origins: Map<String,String>, evidence: JSONObject? = null,
): DraftRevision {
    require(row in rows && row.status=="placed") { "内容已经变化，请重新打开。" }
    require(row.tool !in setOf("propose_delete","complete_task")) { "这项操作不能编辑。" }
    require(fields.isNotEmpty()) { "请指定要修改的字段。" }
    val payload = JSONObject(row.payload)
    val before = payload.getJSONObject("after")
    if (payload.has("pendingReminder") && fields.keys.any { it.endsWith("Time") || it.endsWith("Reminder") || it=="reminderPlan" }) {
        require(source!="model" || origins["reminderPlan"]=="user") { "请先说明提醒时间。" }
        if (fields.any { (key,value) ->
            (key.endsWith("Time") || key.endsWith("Reminder") || key=="reminderPlan") && value != before.optString(key)
        }) payload.remove("pendingReminder")
    }
    if (evidence==null || fields.keys.any { it.endsWith("Time") || it.endsWith("Date") }) {
        payload.remove("pendingTime")
        payload.remove("pendingPeriod")
    }
    val kind = requireNotNull(row.targetType)
    payload.applyDraftFields(kind,fields,records)
    if (fields.keys.any { it.endsWith("Time") || it.endsWith("Date") }) payload.remove("period")
    val versioned = evidence!=null || payload.checkedProtocol()==CURRENT_PROTOCOL
    val feedback = if (turn.detachedDraft)
        payload.trackChanges(before,fields,source,sourceMessageId ?: card.messageId,origins,card.takeIf { versioned },evidence) else null
    return DraftRevision(row.copy(payload=payload.toString(),updateTime=now),feedback)
}
