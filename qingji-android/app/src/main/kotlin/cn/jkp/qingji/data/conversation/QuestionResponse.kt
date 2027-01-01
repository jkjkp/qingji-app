package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionType
import java.util.UUID
import org.json.JSONObject

internal fun SessionMessage.isConversationInput() = role=="user" && (kind=="message" || kind=="interaction_response")

/** 仅使用持久化的单向合并关系，不能按时间、相邻序号或相同文字猜测。 */
internal fun SessionTurn.mergedSuccessor(): Long? {
    if (params?.contains("\"mergedInto\"")!=true) return null
    val next = JSONObject(params).opt("mergedInto")
    return if (next is Long || next is Int) (next as Number).toLong().takeIf { it>id } else null
}

/** 队列身份只在链尾。按会话里的单向替换关系逆序扫一次，不能按相邻序号或时间扩大到别的输入。 */
private fun SessionState.withMergedPredecessors(ends: Set<Long>): Set<Long> {
    val upper = ends.maxOrNull() ?: return emptySet()
    return buildSet {
        addAll(ends)
        for (old in turns.values.toList().asReversed()) {
            if (old.id < upper && old.mergedSuccessor() in this) add(old.id)
        }
    }
}

/** 仅在本次读锁或事务内使用。重新绑定恢复回合后，它自己的链不再受阻。 */
internal fun SessionState.deferredInputTurns(): Set<Long> = withMergedPredecessors(
    turns.values.filter { it.deferredCaptureId != null }.mapTo(mutableSetOf()) { it.id }
)

/** 投影和事务共用本次输入范围。连发只沿会话里已记录的替换链回溯，保留每条用户消息自己的 ID。 */
internal fun SessionState.turnInputs(
    turn: SessionTurn, params: JSONObject = JSONObject(turn.params ?: "{}"),
): List<SessionMessage> {
    require(turn.conversationId==id)
    val merged = withMergedPredecessors(setOf(turn.id))
    val upper = params.optLong("inputSeq",Long.MAX_VALUE)
    if (params.has("historyInputId")) {
        val source = messages[params.exactLong("historyInputId")]
        require(source!=null && source.turnId==turn.id && source.seq==upper && source.isOriginalInput(this))
        return listOf(source)
    }
    return messages.values.filter {
        it.turnId in merged && it.seq <= upper && it.isConversationInput() && (it.actionKey==null ||
            interactions[it.interactionId]?.type!=InteractionType.Proposal)
    }
}

/** 校验发生在原始 JSON 上，不能先用 getInt/getLong 截断小数、溢出值或转换字符串。 */
internal data class QuestionResponse(
    val interactionId: Long, val revision: Int, val status: String, val sourceMessageId: Long? = null,
) {
    init {
        require(interactionId>0 && revision>0 && status in setOf(
            DecisionStatus.Answered, DecisionStatus.Skipped, DecisionStatus.Superseded,
        )) { "问题编号、版本或状态无效。" }
        require(sourceMessageId==null || sourceMessageId>0) { "回答来源应为 currentInputs 中的消息编号。" }
    }

    fun json(): JSONObject = JSONObject().put("interactionId",interactionId).put("revision",revision).put("status",status)
        .put("sourceMessageId",sourceMessageId)

    companion object {
        fun read(raw: JSONObject): QuestionResponse {
            require(raw.keys().asSequence().all { it in setOf("interactionId","revision","status","sourceMessageId") })
            val revision = raw.exactLong("revision")
            require(revision in 1L..Int.MAX_VALUE.toLong()) { "问题版本无效。" }
            val source = if (raw.has("sourceMessageId")) raw.exactLong("sourceMessageId") else null
            return QuestionResponse(raw.exactLong("interactionId"),revision.toInt(),
                requireNotNull(raw.opt("status") as? String),source)
        }
    }
}

/** 随本批助手消息送入事务，持久化前移除，避免重新执行历史关联。 */
internal fun JSONObject.withQuestionResponse(link: QuestionResponse?) {
    if (link==null) remove("pendingQuestionResponse") else put("pendingQuestionResponse",link.json())
}

internal fun JSONObject.takeQuestionResponse(): QuestionResponse? {
    if (!has("pendingQuestionResponse")) return null
    require(optString("role")=="assistant" && has("tool_calls"))
    return QuestionResponse.read(requireNotNull(remove("pendingQuestionResponse") as? JSONObject))
}

/** 允许跨工具轮复用相同的关联。另一问题和另一种状态都不能再消费这条输入。 */
internal fun SessionState.checkQuestionResponse(
    turn: SessionTurn, link: QuestionResponse,
): Pair<SessionInteraction,SessionMessage>? {
    val row = interactions[link.interactionId]
    require(turn.usesCurrentProtocol && row != null && row.isInlineQuestion && row.revision==link.revision && !row.blocking &&
        turns[row.turnId]?.usesCurrentProtocol==true && JSONObject(row.definition).opt("draftProtocol")==CURRENT_PROTOCOL) {
        "请核对 recentQuestions 的编号和版本。responseTo 只能用于待回答问题，单独修正操作提案时不要传此字段。"
    }
    val params = JSONObject(requireNotNull(turn.params))
    val seq = params.exactLong("inputSeq")
    val inputs = turnInputs(turn,params)
    require(turns[turn.id]==turn && inputs.lastOrNull()?.let { it.seq==seq && it.turnId==turn.id }==true) {
        "回答所属的运行或输入已变化。"
    }
    val input = if (link.sourceMessageId==null) requireNotNull(inputs.singleOrNull()) {
        "本轮有多条输入，请用 sourceMessageId 指明回答对应的 currentInputs.messageId。"
    } else inputs.singleOrNull { it.id==link.sourceMessageId }
    require(input!=null && input.conversationId==id && input.kind=="message" && input.status=="complete" &&
        input.seq>messages.getValue(row.messageId).seq && (input.interactionId==null || input.interactionId==row.id)) {
        "缺少当前问题对应的用户输入。"
    }
    require(interactions.values.none { it.responseMessageId==input.id && it.id!=row.id && it.isInlineQuestion }) {
        "这条输入已经回答了另一个问题。"
    }
    if (row.responseMessageId==input.id && row.decisionStatus==link.status) return null
    require(activeTurn==turn && turn.status=="running" && row.decisionStatus==DecisionStatus.Pending &&
        input.actionKey==null) { "问题已处理或本轮对话已结束。" }
    return row to input
}

/** 只有通过校验的动作才能在自己的会话事务中落下关联。原问题和原话均保留原位置。 */
internal fun SessionTransaction.respondToQuestion(turn: SessionTurn, link: QuestionResponse, now: Long) {
    val (row,input) = state.checkQuestionResponse(turn,link) ?: return
    recordResponse(row,input,link.status,now)
}

private fun SessionTransaction.recordResponse(row: SessionInteraction, input: SessionMessage, status: String, now: Long) {
    val text = requireNotNull(state.bodies.read(listOf(input)).single().content?.takeIf { it.isNotBlank() })
    val data = JSONObject().put("type","question_response").put("interaction_id",row.id).put("revision",row.revision)
        .put("source","composer").put("status",status).put("text",text)
    record(row.copy(decisionStatus=status,response=data.toString(),responseMessageId=input.id,
        responseKey=UUID.randomUUID().toString(),answeredTime=now,updatedTime=now))
}

/** 读工具返回后仍可能发生手动跳过。此时不能声称已关联，写操作则由事务整体回滚。 */
internal fun SessionTransaction.checkpointQuestion(
    turn: SessionTurn, batch: List<JSONObject>, next: String, now: Long,
) {
    val link = batch.firstOrNull()?.takeQuestionResponse() ?: return
    if (next=="terminal") return respondToQuestion(turn,link,now)
    val receipts = batch.drop(1)
    require(receipts.isNotEmpty() && receipts.all { it.optString("role")=="tool" })
    if (receipts.any { JSONObject(it.getString("content")).has("error") }) return
    val (row,input) = try {
        state.checkQuestionResponse(turn,link) ?: return
    } catch (_: IllegalArgumentException) {
        val body = JSONObject().put("status","rejected").put("saved",false)
            .put("error","问题已变化，未关联本次回答。").put("code","stale_question")
        receipts.forEach { it.put("content",body.toString()) }
        return
    }
    recordResponse(row,input,link.status,now)
}
