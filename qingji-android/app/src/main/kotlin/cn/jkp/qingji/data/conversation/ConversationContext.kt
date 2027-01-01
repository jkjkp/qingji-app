package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionType
import org.json.JSONObject

internal fun SessionInteraction.hasOpenQuestionCall() =
    blocking && type!=InteractionType.Proposal && JSONObject(definition).optString("toolCallId").isNotEmpty()

internal fun SessionInteraction.pendingHistoricalQuestion() = !isInlineQuestion &&
    decisionStatus==DecisionStatus.Pending && type in setOf(InteractionType.Choice, InteractionType.Input)

/** 复杂补充开启模型回合，用户原话仍然回复当时那条助手消息。 */
internal fun SessionState.referencedInteraction(params:String) = params.takeIf { it.contains("draftTarget") }
    ?.let { JSONObject(it).optJSONObject("draftTarget") }?.let { target ->
    interactions[target.optLong("id")]?.takeIf { it.conversationId==id && it.messageId==target.optLong("messageId") &&
        it.batchId==target.optString("batch") && it.revision==target.optInt("revision") && !it.draftSuspended &&
        it.decisionStatus==DecisionStatus.Pending }
}
