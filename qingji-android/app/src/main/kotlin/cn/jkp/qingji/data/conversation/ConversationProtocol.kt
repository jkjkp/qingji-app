package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.domain.interaction.InteractionType
import cn.jkp.qingji.domain.interaction.DecisionStatus
import org.json.JSONObject

/** 会话文件的格式标记只决定解码和恢复方式，不选择另一套引擎。 */
internal fun JSONObject.checkedProtocol(): Int {
    if (!has("draftProtocol")) return 0
    val version = opt("draftProtocol")
    require(version is Int && version in 1..CURRENT_PROTOCOL) { "暂不支持该对话版本，请更新应用。" }
    return version
}

internal val SessionTurn.usesCurrentProtocol get() = JSONObject(params ?: "{}").checkedProtocol()==CURRENT_PROTOCOL

internal fun JSONObject.currentRequest(): JSONObject {
    checkedProtocol()
    return put("draftProtocol",CURRENT_PROTOCOL)
}

/** 不复用旧决定、不拼入历史调用。选项回复按其自身消息编号取回，不追加第二份用户发言。 */
internal fun JSONObject.bindHistoricalInput(input: SessionMessage, boundary: Long): JSONObject {
    remove("reviewedCards")
    return put("inputSeq",input.seq).put("inputSource","history").put("autoEligible",false)
        .put("historyInputId",input.id).put("protocolAfter",boundary)
}

internal fun SessionMessage.isOriginalInput(state: SessionState): Boolean {
    if (!isConversationInput() || status!="complete") return false
    if (actionKey==null) return kind=="message"
    val card = state.interactions[interactionId] ?: return false
    return card.responseMessageId==id && card.responseKey==actionKey &&
        card.type in setOf(InteractionType.Choice,InteractionType.Input,InteractionType.QuickReply) && card.decisionStatus==DecisionStatus.Answered
}

/** 已有提案保留原协议以完成冻结校验和回执。只有需要继续推理的旧运行才追加转换事件。 */
internal suspend fun TurnRepository.prepareRun(turn: SessionTurn): SessionTurn {
    if (turn.status=="terminal" || turn.detachedDraft || turn.usesCurrentProtocol) return turn
    return storage.change(turn.conversationId,clock) {
        val current = state.turns.getValue(turn.id)
        if (current!=turn || state.proposals.values.any { it.turnId==turn.id }) return@change current
        if (turn.status=="waiting_user" && turn.lastError==null) return@change current
        require(state.activeTurn==turn || state.activeTurn==null) { "请先完成当前请求。" }
        val options = JSONObject(turn.params ?: "{}").currentRequest()
        if (!options.has("localReview")) {
            val input = state.messages.values.lastOrNull { row ->
                row.turnId==turn.id && row.isOriginalInput(state)
            }
            if (input==null || turn.resumeMessageId?.let { it!=input.id }==true ||
                options.has("draftTarget") && state.referencedInteraction(options.toString())==null) {
                return@change checkpointIn(this,turn,"terminal",emptyList(),abort=true,
                    error="原请求或引用已失效，未执行。请核对历史消息后重新提出。")
            }
            options.bindHistoricalInput(input,state.lastSeq)
        }
        turn.copy(params=options.toString(),noProgressSignature=null,updateTime=clock.nowMillis()).also(::record)
    }
}
