package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionType
import org.json.JSONObject
import org.json.JSONArray

internal fun SessionState.question() = interactions.values.lastOrNull {
    !it.isV3Question && it.decisionStatus==DecisionStatus.Pending && it.type in setOf(InteractionType.Choice, InteractionType.Input)
}

/** 复杂补充开启模型回合，用户原话仍然回复当时那条助手消息。 */
internal fun SessionState.referencedInteraction(params:String) = params.takeIf { it.contains("draftTarget") }
    ?.let { JSONObject(it).optJSONObject("draftTarget") }?.let { target ->
    interactions[target.optLong("id")]?.takeIf { it.conversationId==id && it.messageId==target.optLong("messageId") &&
        it.batchId==target.optString("batch") && it.revision==target.optInt("revision") && !it.draftSuspended &&
        it.decisionStatus==DecisionStatus.Pending }
}

internal data class ReplyContext(val waiting:Boolean, val pending:List<PendingDraft>, val choices:JSONArray?)

/** 候选项仅对紧随该问题的一次答复有效，提问时的顺序和版本不能由当前显示顺序替代。 */
internal fun SessionState.replyContext(): ReplyContext {
    val last = recent(1).singleOrNull()?.takeIf { it.role=="assistant" && it.kind=="message" }
    val meta = last?.payload?.takeIf { it.contains("reminderQuestion") || it.contains("replyChoices") }
        ?.let { runCatching { JSONObject(it) }.getOrNull() }
    return ReplyContext(question()!=null || meta?.has("reminderQuestion")==true, pendingDrafts(), meta?.optJSONArray("replyChoices"))
}

/** 只生成本次请求的语义视图。没有新文件事件，按钮响应和业务回执仍由协议表达。 */
internal fun SessionState.semanticRows(turn: SessionTurn): List<SessionMessage> {
    val target = JSONObject(turn.params ?: "{}").optJSONObject("draftTarget")
    val draft = target?.let { key -> pendingDrafts().singleOrNull {
        it.card.id==key.optLong("id") && it.card.revision==key.optInt("revision") &&
            it.card.batchId==key.optString("batch") && it.card.messageId==key.optLong("messageId") && !it.suspended
    } }
    val addressed = draft?.card?.id
    val supplements = messages.values.asSequence().filter { it.interactionId==addressed && addressed!=null &&
        it.actionKey==null && it.kind in setOf("interaction_response","execution_result") }
        .map { it.id }.toList().takeLast(8).toSet()
    val sourceId = draft?.rows?.firstOrNull()?.let { JSONObject(it.payload).optLong("sourceMessageId") }
    val filtered = messages.values.filter { row ->
        when {
            row.id in supplements || row.id==sourceId -> true
            row.kind in setOf("interaction_response","execution_result","action_response") -> false
            row.turnId==turn.id -> true
            row.isCompacted || turns[row.turnId]?.deferredCaptureId!=null -> false
            else -> true
        }
    }
    return bodies.read(filtered).map { row ->
        if (row.id !in supplements) row
        else {
            val prefix = if (row.role=="user") "【补充原话】" else "【本次调整反馈】"
            val projection=JSONObject().put("role",row.role).put("content",prefix+row.content.orEmpty())
            row.copy(kind="draft_context",payload=projection.toString())
        }
    }
}
