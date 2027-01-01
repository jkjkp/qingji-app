package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 审阅凭据来自发送时的本地视口快照。工具参数不能声明自己已经展示过。 */
internal fun JSONObject.reviewSelection(card: SessionInteraction): Set<Long>? {
    val snapshots = optJSONArray("reviewedCards") ?: return null
    for (i in 0 until snapshots.length()) {
        val item = snapshots.getJSONObject(i)
        if (item.optLong("id")!=card.id || item.optLong("owner")!=card.messageId ||
            item.optString("batch")!=card.batchId || item.optInt("revision")!=card.revision) continue
        val selected = item.getJSONArray("selected")
        return (0 until selected.length()).map { selected.getLong(it) }.toSet()
    }
    return null
}

private fun JSONObject.reviewed(card: SessionInteraction, chosen: Set<Long>) =
    chosen.isNotEmpty() && reviewSelection(card)==chosen

internal fun SessionState.verifyTypedDecision(card: SessionInteraction, receipt: JSONObject, chosen: Set<Long>) {
    val input = requireNotNull(messages[card.responseMessageId])
    val turn = requireNotNull(turns[input.turnId])
    val config = JSONObject(requireNotNull(turn.params))
    require(turn.usesCurrentProtocol && turn.captureId==null && turn.resumeMessageId==null && !turn.abortRequested &&
        !config.has("inputSource") && !config.has("retryOriginal") && config.reviewed(card,chosen) &&
        input.role=="user" && input.actionKey==null && input.kind=="message" && input.status=="complete" &&
        input.seq==config.optLong("inputSeq") && receipt.exactLong("input")==input.id &&
        receipt.exactLong("owner")==card.messageId && receipt.optString("batch")==card.batchId &&
        receipt.optString("key")==card.responseKey) { "文字确认的原话或审阅版本已失效。" }
}

/** 展示与决定共用目标核实。未复核通过的请求只展示，不得调用按钮模拟用户点击。 */
internal suspend fun SessionTransaction.reviewProposal(
    turns: TurnRepository, records: BusinessRecords, turn: SessionTurn, call: ToolCallInput,
    assistant: JSONObject, approved: Set<Long>, now: Long,
): SessionTurn {
    require(turn.usesCurrentProtocol && call.name in setOf("show_proposal","confirm_proposal"))
    val args = JSONObject(call.arguments)
    val result = JSONObject().put("role","tool").put("tool_call_id",call.id)
    state.checkProposalCalls(turn,listOf(call),listOf(assistant,result))
    val input = requireNotNull(state.proposalInput(turn))
    val card = state.interactions[args.exactLong("interactionId")]?.takeIf {
        it.type=="proposal" && it.conversationId==turn.conversationId &&
            state.messages.getValue(it.messageId).seq<input.seq
    }
    suspend fun finish(text: String?, open: Boolean=false, status: String="unavailable"): SessionTurn {
        val body = JSONObject().put("status",status).put("interactionId",card?.id).put("revision",card?.revision)
        result.put("content",body.toString())
        val batch = mutableListOf(assistant,result)
        if (text!=null) batch += JSONObject().put("role","assistant").put("content",text)
            .put("reviewEntry",if (open) "open" else null)
        return turns.checkpointIn(this,turn,"terminal",batch,replyTo=card)
    }
    if (card==null) return finish("找不到对应的操作，请说明要核对哪一项。")
    if (card.decisionStatus!=DecisionStatus.Pending) return finish(when {
        card.decisionStatus==DecisionStatus.Cancelled -> "这次操作已取消，没有保存。"
        card.executionStatus==ExecutionStatus.Succeeded -> "这次操作已完成，不会重复执行。"
        else -> "这次操作已结束，请核对原记录。"
    })
    val draft = state.requireDraft(card,allowSuspended=true)
    val scope = state.proposalScope(turn,card)
    if (args.exactLong("revision")!=card.revision.toLong())
        return finish("内容已有变化，请重新核对。",true,"stale")
    if (call.name=="show_proposal") return finish("请核对这份尚未保存的内容。",true,"presented")
    val config = JSONObject(requireNotNull(turn.params))
    val selected = args.getJSONArray("proposalIds")
    val ids = List(selected.length()) { selected.get(it) }
    val valid = approved.isNotEmpty() && approved.size==ids.size && ids.all {
        (it is Int || it is Long) && (it as Number).toLong() in approved
    }
    if (!valid && state.interactions.values.count { it.type=="proposal" && it.decisionStatus=="pending" }>1)
        return finish("还没有提交。请说明要处理哪份内容，或在对应卡片上确认。",status="ambiguous")
    if (!valid || !config.reviewed(card,approved) || turn.captureId!=null || turn.resumeMessageId!=null ||
        config.has("inputSource") || config.has("retryOriginal") || turn.roundCount!=0 ||
        input.actionKey!=null || state.turnInputs(turn).size!=1 || scope.typedIds!=setOf(input.id) ||
        scope.selected!=null || scope.reference?.has("field")==true || draft.suspended || !draft.turn.usesCurrentProtocol ||
        state.messages.values.lastOrNull { it.role=="user" }?.id!=input.id ||
        state.interactions.values.any { it.responseMessageId==input.id } ||
        approved.any { id -> draft.rows.none { it.id==id } } ||
        scope.reference?.let { it.has("item") && approved!=setOf(it.exactLong("item")) }==true)
        return finish("还没有提交，请核对后确认。",true,"review_required")
    val chosen = draft.rows.filter { it.id in approved }
    try {
        records.verifyDraft(chosen)
    } catch (conflict: DraftConflict) {
        return finish(conflict.message ?: "原记录已经变化，请重新核对。",true,"conflict")
    }
    val key = UUID.randomUUID().toString()
    val receipt = JSONObject().put("source","typed").put("action",InteractionAction.Confirm)
        .put("revision",card.revision).put("selected",JSONArray(approved.sorted())).put("key",key)
        .put("owner",card.messageId).put("batch",card.batchId).put("input",input.id)
    finish(null,status="accepted")
    record(card.copy(decisionStatus=DecisionStatus.Confirmed,executionStatus=ExecutionStatus.Queued,
        response=receipt.toString(),responseKey=key,responseMessageId=input.id,answeredTime=now,updatedTime=now))
    freezeBatch(requireNotNull(card.batchId),approved,now)
    return draft.turn
}
