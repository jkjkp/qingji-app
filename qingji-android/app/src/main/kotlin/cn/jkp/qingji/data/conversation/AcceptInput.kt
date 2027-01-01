package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.Rename
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import java.time.ZoneId
import java.util.UUID
import org.json.JSONObject

/** 原文和替换关系在同一条文件事务中落盘。事务失败时旧回合仍可继续，网络取消只在提交后发出。 */
internal suspend fun TurnRepository.acceptInput(
    tx: SessionTransaction, text: String, model: String, endpoint: String, raw: String, now: Long, new: Boolean,
): SessionTurn = with(tx) {
    val options = JSONObject(raw)
    val key = options.optString("clientMessageId").ifBlank { UUID.randomUUID().toString() }
    require(key.length <= 96)
    state.turns.values.lastOrNull { it.params?.contains(key)==true && JSONObject(it.params).optString("clientMessageId")==key }
        ?.let { duplicate ->
            val original = state.messages.values.first { it.turnId==duplicate.id && it.role=="user" }
            require(state.bodies.read(listOf(original)).single().content == text) { "同一发送标识不能替换原文" }
            return duplicate
        }
    val target = options.optJSONObject("draftTarget")
    val card = if (target==null) null else requireNotNull(state.referencedInteraction(raw)) { "引用已变化，请重新核实。" }
    if (card!=null && target!!.has("item")) require(state.requireDraft(card).rows.any { it.id==target.getLong("item") })
    val title = text.trim().take(36)
    val greeting = Regex("(?i)(?:你好[呀啊]?|您好|嗨|在吗|早上好|hi|hello)[！!？?。 ]*")
    if (new) record(Rename(title,now,provisional=greeting.matches(title)))
    else if (state.provisionalTitle && greeting.matches(state.title.orEmpty()) && !greeting.matches(title)) {
        val topic = title.substringBefore('，').substringBefore('。').trim()
        if (topic.isNotEmpty()) record(Rename(topic,now))
    }
    val prior = state.activeTurn
    if (prior != null) {
        val legacyQuestion = state.interactions.values.lastOrNull { it.turnId==prior.id && it.pendingHistoricalQuestion() }
        val operations = state.proposals.values.filter { it.turnId==prior.id }
        val placed = operations.filter { it.status=="placed" }
        when {
            prior.status=="waiting_user" && placed.isNotEmpty() -> {
                detach(prior,placed,now)
                state.interactions.values.singleOrNull { it.batchId==placed.first().batchId && it.turnId==prior.id }
                    ?.takeIf { it.blocking }?.let { record(it.copy(blocking=false)) }
            }
            prior.status=="waiting_user" && legacyQuestion!=null -> with(this@acceptInput) {
                tx.closeQuestion(legacyQuestion,skipped=false)
                if (state.activeTurn==prior) checkpointIn(tx,prior,"terminal",emptyList())
            }
            prior.captureId!=null && (prior.status=="running" || prior.lastError!=null && state.readingCapture(prior)) ->
                interruptIn(tx,prior.id,true)
            // 执行结果可能已落盘，回合仍在生成最后说明。只合并尚未产生自身提案的输入。
            prior.status=="running" && prior.usesCurrentProtocol && operations.isEmpty() -> {
                val previous = JSONObject(prior.params!!).put("mergedInto",state.maxTurn+1)
                record(prior.copy(status="terminal",abortRequested=true,params=previous.toString(),updateTime=now))
            }
            prior.status=="running" -> interruptIn(tx,prior.id,true)
            else -> checkpointIn(tx,prior,"terminal",emptyList(),abort=true)
        }
    }
    require(state.activeTurn==null) { "上一条操作尚未完成，请稍后再试" }
    val pending = state.interactions.values.filter {
        it.batchId!=null && it.decisionStatus==DecisionStatus.Pending
    }.takeLast(16)
    if (pending.isNotEmpty()) options.put("pendingAtInput",org.json.JSONArray(pending.map { item ->
        JSONObject().put("interactionId",item.id).put("messageId",item.messageId).put("revision",item.revision)
    }))
    if (state.interactions.values.any { it.isInlineQuestion && it.decisionStatus==DecisionStatus.Pending })
        options.put("openQuestionAtInput",true)
    options.put("clientMessageId",key).put("zone",options.optString("zone").ifBlank { ZoneId.systemDefault().id })
        .put("inputSeq",state.lastSeq+1)
        .put("autoEligible",!options.has("inputSource") && prior==null && card==null && state.pendingTurn==null)
    val id = insert(SessionTurn(conversationId=state.id,status="pending",model=model,endpoint=endpoint,
        params=options.toString(),createTime=now,updateTime=now))
    checkpointIn(tx,state.turns.getValue(id),"running",listOf(JSONObject().put("role","user").put("content",text)),replyTo=card)
}

internal suspend fun TurnRepository.bindModel(
    turn: SessionTurn, model: String, endpoint: String, params: JSONObject,
): SessionTurn = storage.change(turn.conversationId,clock) {
    require(state.turns[turn.id]==turn && (state.activeTurn==null || state.activeTurn==turn))
    require(turn.status in setOf("running","waiting_user") && !turn.detachedDraft && !turn.abortRequested)
    require(turn.usesCurrentProtocol && params.checkedProtocol()==CURRENT_PROTOCOL && state.proposals.values.none { it.turnId==turn.id })
    val bound = JSONObject(turn.params!!)
    bound.remove("deferredRead")
    // 只替换当前选择提供的配置。原始输入、来源、版本与先前的权限限制都由文件事务保留。
    val reset = turn.roundCount>0 && (turn.model!=model || turn.endpoint!=endpoint ||
        bound.opt("provider")!=params.opt("provider") || bound.opt("support")!=params.opt("support"))
    if (reset) bound.put("protocolAfter",state.lastSeq)
    if (turn.roundCount>0 || turn.status!="running" || turn.captureId!=null || !params.optBoolean("autoEligible"))
        bound.put("autoEligible",false)
    for (key in listOf("provider","max","support")) if (params.has(key)) bound.put(key,params.get(key))
    turn.copy(status="running",lastError=null,params=bound.toString(),model=model,endpoint=endpoint)
        .also(::record)
}


/** 继续同一条失败请求。原选项、字段引用与发送时区绑定原始记录，不能重放已提交操作。 */
internal suspend fun TurnRepository.retryOriginal(turn: SessionTurn): SessionTurn =
    storage.change(turn.conversationId,clock) {
        require(turn.usesCurrentProtocol && turn.status=="terminal" && !turn.abortRequested && turn.captureId==null &&
            state.pendingTurn==null && turn.id==state.maxTurn && state.turns[turn.id]==turn &&
            state.proposals.values.none { it.turnId==turn.id } &&
            state.interactions.values.none { it.turnId==turn.id }) { "请求已经变化，请重新核实。" }
        val latest = state.messages.values.lastOrNull()
        val retryWrite = latest?.takeIf { it.role=="assistant" && it.turnId==turn.id }
            ?.let { state.bodies.read(listOf(it)).single().payload }?.let(::JSONObject)?.optBoolean("retryWrite")
        require(!turn.lastError.isNullOrBlank() || retryWrite==true) { "这次请求已完成。" }
        val params = JSONObject(turn.params!!)
        val input = requireNotNull(state.proposalInput(turn))
        require(input.id==state.messages.values.lastOrNull { it.role=="user" }?.id)
        if (params.has("draftTarget")) require(state.referencedInteraction(turn.params)!=null) {
            "引用已变化，请重新核实。"
        }
        if (input.actionKey!=null) {
            val card = requireNotNull(state.interactions[input.interactionId])
            require(card.isInlineQuestion && card.responseMessageId==input.id && card.responseKey==input.actionKey &&
                card.decisionStatus==DecisionStatus.Answered && input.replyToMessageId==card.messageId)
            input.optionTargets()?.forEach { target ->
                val selected = requireNotNull(state.interactions[target.interactionId])
                require(selected.revision==target.revision && state.requireDraft(selected).rows.any { it.id==target.proposalId }) {
                    "原选项对应的内容已变化，请重新选择。"
                }
            }
        }
        params.put("protocolAfter",state.lastSeq).put("autoEligible",false).put("retryOriginal",true)
        turn.copy(status="running",lastError=null,noProgressSignature=null,params=params.toString(),
            updateTime=clock.nowMillis()).also(::record)
    }
