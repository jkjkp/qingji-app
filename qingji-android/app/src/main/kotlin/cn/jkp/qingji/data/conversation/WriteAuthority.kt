package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import org.json.JSONObject

internal val directTools = setOf("propose_task","propose_entry","propose_idea","propose_label","complete_task")

/** 只用于独立复核。不可序列化成授权，也不能给后续准备的另一份变更复用。 */
class ProposalReview internal constructor(
    private val owner: SessionTurn, private val call: ToolCallInput, private val payload: String,
    val messageId: Long, val input: String, val action: String, private val targetId: Long?, private val kind: String,
) {
    val tool get() = call.name
    val fields: JSONObject get() = JSONObject(payload).getJSONObject("after").put("kind",kind).put("id",targetId)

    internal fun matches(other: ProposalReview?): Boolean = other!=null && owner==other.owner &&
        call==other.call && payload==other.payload && messageId==other.messageId && input==other.input &&
        action==other.action && targetId==other.targetId && kind==other.kind
}

/** 即使模型明确要求执行，也必须同时满足本机的身份、来源、操作和配置限制。 */
internal suspend fun SessionState.reviewFor(
    turn: SessionTurn, call: ToolCallInput, row: SessionProposal, original: SessionMessage?,
    independentReview: Boolean = false, alwaysConfirm: suspend () -> Boolean,
): ProposalReview? {
    val params = JSONObject(turn.params ?: "{}")
    if (params.checkedProtocol()!=CURRENT_PROTOCOL || params.opt("autoEligible")!=true ||
        params.has("draftTarget") || params.has("inputSource") || turn.captureId!=null || turn.lastError!=null || turn.abortRequested ||
        turn.resumeMessageId!=null || turn.status!="running" || turn!=activeTurn || turn!=turns[turn.id]) return null
    val source = original ?: return null
    val input = source.content?.takeIf { it.isNotBlank() } ?: return null
    val userPayload = source.payload?.let(::JSONObject) ?: return null
    // 消息版本来自本地持久化，不属于用户操作。带按钮、选项等额外载荷时仍须确认。
    if (userPayload.opt("role")!="user" || userPayload.opt("content")!=input ||
        userPayload.has("draftProtocol") && userPayload.opt("draftProtocol")!=CURRENT_PROTOCOL ||
        userPayload.keys().asSequence().any { it !in setOf("role","content","draftProtocol") }) return null
    if (source.actionKey!=null || source.interactionId!=null || source.replyToMessageId!=null ||
        source.seq!=params.optLong("inputSeq") || messages.values.lastOrNull { it.role=="user" }?.id!=source.id) return null
    if (interactions.values.any { it.responseMessageId==source.id ||
        it.decisionStatus==DecisionStatus.Pending && (!independentReview || it.blocking || it.turnId==turn.id) }) return null
    // 有旧卡时只允许本次完整原话发起的独立操作进入只读复核。
    if (interactions.values.any { it.decisionStatus==DecisionStatus.Pending } &&
        (turnInputs(turn).size!=1 || proposals.values.any { old ->
            old.status=="placed" && old.targetType==row.targetType &&
                (row.targetId!=null && old.targetId==row.targetId ||
                 old.tool==row.tool && sameAddition(row,JSONObject(old.payload),JSONObject(row.payload)))
        })) return null
    if (proposals.values.any { it.turnId==turn.id }) return null
    val payload = JSONObject(row.payload)
    if (row.targetType=="entry" && payload.getJSONObject("after").has("currency")) return null
    if (call.name!=row.tool || row.tool !in directTools || !payload.optBoolean("explicit") ||
        payload.has("titleReview") || payload.has("pendingReminder") || payload.has("localEdit")) return null
    val origins = payload.getJSONObject("operationOrigins")
    // 记账类别与收支方向是模型按原话映射的字段，允许标 model；金额、标题等其余字段仍须来自本条原话。
    if (origins.length()==0 || origins.keys().asSequence().any {
        val origin = origins.getJSONObject(it)
        val from = origin.optString("source")
        val mapped = row.tool=="propose_entry" && it in setOf("type","category") && from=="model"
        (from!="user" && !mapped) || origin.optLong("messageId")!=source.id
    }) return null
    val action = if (row.tool=="complete_task") {
        if (row.targetId==null || !origins.has("id")) return null
        if (payload.getJSONObject("after").optBoolean("undone")) "undo_completion" else "complete"
    } else {
        if (row.targetId!=null || row.tool=="propose_label" && payload.optString("action")!="create" ||
            alwaysConfirm()) return null
        // 重述刚保存的待办或想法只生成确认卡。保留用户确实要另记一条的能力，不按金额合并账目。
        val lastSaved = proposals.values.lastOrNull { it.status=="done" }
        if (row.tool in setOf("propose_task","propose_idea") && lastSaved?.tool==row.tool &&
            sameAddition(row,JSONObject(lastSaved.payload),payload)) return null
        // 先前取消的同一操作不能凭重放的参数取得自动授权。
        if (proposals.values.any { old ->
            old.status=="cancelled" && old.tool==row.tool && old.targetType==row.targetType &&
                old.targetId==null && sameAddition(row,JSONObject(old.payload),payload)
        }) return null
        "add"
    }
    return ProposalReview(turn,call,row.payload,source.id,input,action,row.targetId,requireNotNull(row.targetType))
}

private fun sameAddition(row: SessionProposal, old: JSONObject, proposed: JSONObject): Boolean {
    val keys = when (row.tool) {
        "propose_task" -> listOf("title")
        "propose_entry" -> listOf("title","amount","type","category")
        "propose_idea" -> listOf("title","content")
        "propose_label" -> listOf("name")
        else -> return false
    }
    return keys.all { old.getJSONObject("after").optString(it)==proposed.getJSONObject("after").optString(it) }
}

/** 迟到输出不能写回会话。逐个绑定本轮工具调用，不接受其他回合的调用或重复 ID。 */
internal fun SessionState.checkProposalCalls(turn: SessionTurn, calls: List<ToolCallInput>, batch: List<JSONObject>) {
    require(turns[turn.id]==turn && activeTurn==turn && turn.status=="running" && !turn.abortRequested) {
        "请求已经变化，请重新核实。"
    }
    require(calls.isNotEmpty() && batch.size==calls.size+1 && batch.first().optString("role")=="assistant")
    val declared = requireNotNull(batch.first().optJSONArray("tool_calls"))
    require(declared.length()==calls.size && calls.distinctBy { it.id }.size==calls.size)
    val used = messages.values.filter { it.turnId==turn.id && it.role=="tool" }.mapNotNull { it.toolCallId }.toSet()
    calls.forEachIndexed { index, call ->
        val declaration = declared.getJSONObject(index)
        val result = batch[index+1]
        require(call.id.isNotBlank() && call.id !in used && declaration.optString("id")==call.id &&
            declaration.optJSONObject("function")?.optString("name")==call.name &&
            result.optString("role")=="tool" && result.optString("tool_call_id")==call.id) {
            "工具调用已过期或与当前操作不符。"
        }
    }
}

internal fun rejectBatch(batch: List<JSONObject>, rows: List<SessionProposal>, reason: String) {
    for (row in rows) batch[JSONObject(row.payload).getInt("index")]
        .put("content",JSONObject().put("error",reason).put("saved",false).toString())
}

/** 恢复时复核已冻结的授权，不能用当前对话或之后改变的设置替换当时的决定。 */
internal fun SessionState.checkTypedDecision(
    card: SessionInteraction, response: JSONObject, rows: List<SessionProposal>, selected: Set<Long>,
) {
    val owner = requireNotNull(turns[card.turnId]) { "原请求不存在。" }
    if (JSONObject(owner.params ?: "{}").checkedProtocol()!=CURRENT_PROTOCOL) return
    require(card.conversationId==id && owner.detachedDraft && card.batchId!=null &&
        JSONObject(owner.params!!).optString("detachedBatch")==card.batchId &&
        card.revision==response.optInt("revision") && rows.all { it.turnId==owner.id }) { "授权版本已改变。" }
    when (response.optString("source")) {
        "typed" -> verifyTypedDecision(card,response,selected)
        "button" -> {
            val answer = requireNotNull(messages[card.responseMessageId])
            require(answer.role=="user" && answer.kind=="interaction_response" && answer.interactionId==card.id &&
                answer.actionKey==card.responseKey && answer.replyToMessageId==card.messageId) { "请在原卡确认。" }
        }
        "auto" -> {
            val row = rows.single()
            val payload = JSONObject(row.payload)
            require(row.targetType!="entry" || !payload.getJSONObject("after").has("currency")) { "外币账目需要手动确认。" }
            val message = requireNotNull(messages[response.exactLong("reviewedInput")])
            require(selected==setOf(row.id) && card.responseMessageId==null && message.turnId==owner.id &&
                message.id==payload.exactLong("sourceMessageId") && message.role=="user" && message.actionKey==null &&
                row.tool in directTools && (row.targetId==null || row.tool=="complete_task") &&
                payload.optBoolean("explicit") && !payload.has("titleReview")) { "自动执行依据不完整。" }
        }
        else -> throw IllegalArgumentException("这项操作需要在原卡确认。")
    }
}
