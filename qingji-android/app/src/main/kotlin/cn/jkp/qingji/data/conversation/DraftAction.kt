package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** 只操作尚未提交的卡片。模型没有确认、保存、撤销、改变批次或勾选范围的入口。 */
internal suspend fun SessionTransaction.changeProposal(
    turn: SessionTurn, call: ToolCallInput, args: JSONObject, assistant: JSONObject,
    records: BusinessRecords, turns: TurnRepository, now: Long,
): SessionTurn {
    val options = JSONObject(turn.params ?: "{}")
    require(options.checkedProtocol()==CURRENT_PROTOCOL) { "当前请求不能改动先前操作。" }
    val owner = JSONObject(assistant.toString())
    val feedback = (owner.remove("feedback") as? String)?.trim()?.takeIf { it.length in 1..180 }
    owner.put("content","")
    val result = JSONObject().put("role","tool").put("tool_call_id",call.id)
    state.checkProposalCalls(turn,listOf(call),listOf(owner,result))
    val input = requireNotNull(state.proposalInput(turn)) { "找不到当前请求的来源。" }
    val card = requireNotNull(state.interactions[args.exactLong("interactionId")]) { "找不到这条操作。" }
    require(card.revision.toLong()==args.exactLong("revision") && state.messages.getValue(card.messageId).seq<input.seq) {
        "内容已变化，请核对后再修改。"
    }
    val scope = state.proposalScope(turn,card)
    val target = scope.reference
    val selected = scope.selected
    if (turn.captureId!=null) {
        require(options.exactLong("inputSeq")==input.seq) { "原输入的消息已变化。" }
        if (target==null && selected==null) options.optJSONArray("pendingAtInput").checkOriginalCandidate(card)
    }
    val pending = state.requireDraft(card,allowSuspended=true)
    require(pending.turn.detachedDraft)
    val body = JSONObject().put("interactionId",card.id).put("saved",false)
    val continuing = call.name=="cancel_proposal" && args.opt("continueAfter")==true
    val reply = when (call.name) {
        "cancel_proposal" -> {
            require(args.keys().asSequence().all { it in identityKeys || it=="continueAfter" })
            require(!args.has("continueAfter") || args.opt("continueAfter") is Boolean) {
                "continueAfter 必须为布尔值。"
            }
            require(target?.has("field")!=true && (pending.rows.size==1 || target?.has("item")!=true)) {
                "本次只引用了部分内容，不能取消整组操作。"
            }
            selected?.checkSelection(card,pending.rows.map { it.id }.toSet())
            require(state.interactions.values.none { it.batchId!=null && it.responseMessageId==input.id &&
                it.decisionStatus==DecisionStatus.Cancelled }) { "本次已取消一项操作，请勿继续取消其他内容。" }
            if (continuing) {
                // 这是已生效的取消决定。关联冲突须回滚整笔事务，不能按普通读取处理。
                owner.takeQuestionResponse()?.let { respondToQuestion(turn,it,now) }
                body.put("continueAfter",true)
            }
            cancelPending(card,input,now)
            body.put("status","cancelled").put("revision",card.revision)
            feedback?.takeUnless { continuing } ?: "已取消这次操作，没有保存。"
        }
        "update_proposal" -> updatePending(pending,input,args,scope,body,feedback,records,now)
        else -> throw IllegalArgumentException("不支持这项操作。")
    }
    result.put("content",body.toString())
    if (continuing) {
        // 反馈仅在界面指回原卡。本轮模型协议以已配对的工具结果结束，下一条助手回复独立归属。
        draftFeedback(card,turn.id,reply,now)
        return turns.checkpointIn(this,turn,"running",listOf(owner,result),replyTo=card)
    }
    val message = JSONObject().put("role","assistant").put("content",reply)
    if (call.name=="update_proposal") message.put("reviewEntry","link")
    return turns.checkpointIn(this,turn,"terminal",listOf(owner,result,message),replyTo=card)
}

/** 恢复时只接受原输入之前已存在、至今没有修订的候选。手动编辑会改变 revision。 */
internal fun JSONArray?.checkOriginalCandidate(card: SessionInteraction) {
    require(this!=null && (0 until length()).any { index ->
        val candidate = optJSONObject(index) ?: return@any false
        candidate.exactLong("interactionId")==card.id && candidate.exactLong("messageId")==card.messageId &&
            candidate.exactLong("revision")==card.revision.toLong()
    }) { "原先的操作已经变化，请核实当前内容。" }
}

private fun SessionTransaction.cancelPending(card: SessionInteraction, input: SessionMessage, now: Long) {
    val response = JSONObject().put("action",InteractionAction.Cancel).put("selected",JSONArray())
        .put("source","composer").put("revision",card.revision).put("text",input.content)
    record(card.copy(decisionStatus=DecisionStatus.Cancelled,responseMessageId=input.id,
        response=response.toString(),responseKey=UUID.randomUUID().toString(),answeredTime=now,updatedTime=now))
    publishConfirmation(requireNotNull(card.batchId),now,JSONObject(),resume=false)
}

private val patchKeys = setOf("proposalId","set","clear","fieldOrigins")
private val identityKeys = setOf("interactionId","revision")

private fun JSONObject.patchItems(): List<JSONObject> {
    if (!has("changes")) {
        require(keys().asSequence().all { it in identityKeys || it in patchKeys })
        return listOf(this)
    }
    require(keys().asSequence().all { it in identityKeys || it=="changes" }) { "不可混用单项和批量修改。" }
    val requests = requireNotNull(optJSONArray("changes")) { "批量修改需要逐项指定内容。" }
    require(requests.length() in 1..50) { "请一次指定 1 到 50 项。" }
    return List(requests.length()) { i ->
        val item = requireNotNull(requests.optJSONObject(i)) { "请逐项提供修改内容。" }
        require(item.keys().asSequence().all { it in patchKeys }) { "各项必须属于同一张卡和同一版本。" }
        item
    }
}

private fun JSONObject.patch(): Map<String,String> {
    val fields = linkedMapOf<String,String>()
    if (has("set")) {
        val values = requireNotNull(optJSONObject("set")) { "请提供要修改的字段。" }
        for (key in values.keys()) {
            val v = values.get(key)
            require(if (key in draftFlags) v is Boolean else v is String && v.isNotBlank()) {
                "设置需要有效值，清空请单独指定。"
            }
            fields[key] = v.toString()
        }
    }
    if (has("clear")) {
        val cleared = requireNotNull(optJSONArray("clear")) { "清空字段格式无效。" }
        for (i in 0 until cleared.length()) {
            val key = cleared.get(i)
            require(key is String && key !in fields) { "同一字段不能同时设置和清空。" }
            fields[key] = ""
        }
    }
    require(fields.isNotEmpty()) { "请指定需要调整的内容。" }
    requireReminderChoice(fields.keys)
    return fields
}

private suspend fun SessionTransaction.updatePending(
    draft: PendingDraft, input: SessionMessage, args: JSONObject, scope: ProposalScope,
    body: JSONObject, feedback: String?, records: BusinessRecords, now: Long,
): String {
    val requests = args.patchItems()
    require(requests.all { it.has("proposalId") }) { "每个 changes 项都需要 recentSubjects 对应的 proposalId。" }
    val ids = requests.map { it.exactLong("proposalId") }.toSet()
    require(ids.size==requests.size) { "同一项目请合并为一次修改。" }
    scope.selected?.checkSelection(draft.card,ids)
    if (scope.reference?.has("field")==true) require(ids.size==1) { "引用了单个字段，不能同时调整其他项目。" }
    try {
        records.verifyDraft(draft.rows)
    } catch (e: DraftConflict) {
        throw IllegalArgumentException(e.message,e)
    }
    val revisions = requests.map { prepareUpdate(draft,input,it,scope,records,now) }
    // 先比较审阅内容和附带依据；同值重述不能使编辑引用失效。
    val results = revisions.map { it.first.row }.filter { candidate ->
        val prior = draft.rows.single { it.id==candidate.id }
        JSONObject(candidate.payload).toString() != JSONObject(prior.payload).toString()
    }
    val details = revisions.map { it.second }
    results.forEach { record(it) }
    if (results.isNotEmpty()) refreshDraftSummary(results,now)
    body.put("status",if (results.isEmpty()) "unchanged" else "updated").put("revision",state.interactions.getValue(draft.card.id).revision)
    if (args.has("changes")) body.put("items",JSONArray(details))
    else details.single().let { item -> item.keys().forEach { body.put(it,item.get(it)) } }
    val count = results.size
    return when {
        count==0 -> "内容未变，仍待确认。"
        count==details.size && feedback!=null -> feedback
        details.size>1 -> "已调整 $count 项，确认后才会保存。"
        else -> revisions.single().first.feedback ?: "已更新原卡，确认后才会保存。"
    }
}

private suspend fun SessionTransaction.prepareUpdate(
    draft: PendingDraft, input: SessionMessage, args: JSONObject, scope: ProposalScope, records: BusinessRecords, now: Long,
): Pair<DraftRevision,JSONObject> {
    val target = scope.reference
    val id = args.exactLong("proposalId")
    val row = requireNotNull(draft.rows.singleOrNull { it.id==id }) { "项目与原卡不符。" }
    require(target?.has("item")!=true || target.exactLong("item")==id) { "引用的项目与要修改的项目不同。" }
    require(row.tool!="propose_delete" && row.tool!="complete_task") { "这项操作不能编辑。" }
    val fields = args.patch()
    val field = target?.opt("field") as? String
    if (field!=null) require(field in fields && fields.keys.all {
        it==field || field.endsWith("Time") && it==field.removeSuffix("Time")+"Date"
    }) { "本次引用了单个字段，请核对修改范围。" }
    require(args.optJSONObject("fieldOrigins")?.keys()?.asSequence()?.all { it in fields }!=false) {
        "fieldOrigins 只能包含同一项 set 或 clear 中的字段，移除未发生变化的来源。"
    }
    val evidence = state.fieldEvidence(args,input,fields.keys)
    val previous = JSONObject(row.payload)
    val before = previous.getJSONObject("after")
    if (row.targetType=="entry") {
        val data = JSONObject(before.toString()).apply { fields.forEach { (k,v) -> put(k,v) } }
        val current = state.moneyEvidence(requireNotNull(state.turns[input.turnId]),evidence)
        // 升级前的未换算预览可能只在原话和备注中保留单位，修订时仍要核对那笔原价。
        val prior = if (!before.has("currency") && "currency" in fields)
            state.moneyEvidence(draft.turn,previous.optJSONObject("operationOrigins")) else ""
        checkMoneySource(data,fields.keys,current+"\n"+prior)
    }
    val origins = fields.keys.associateWith { key ->
        val fact = evidence.getJSONObject(key)
        val source = fact.getString("source")
        val currentUser = source=="user" && fact.getLong("messageId") in scope.typedIds
        val prior = previous.optJSONObject("fieldOrigins")?.optJSONObject(key)
        if (fields[key]=="" || prior?.optString("source")=="manual") require(currentUser) {
            "清空或覆盖手改须有本次明确纠正。对每个相关字段传 fieldOrigins，source=user、messageId 取本轮实际纠正的原话，不能用选项或历史消息。"
        }
        source
    }
    val revision = draft.revised(row,fields,records,now,source="model",
        sourceMessageId=input.id,origins=origins,evidence=evidence)
    val payload = JSONObject(revision.row.payload)
    val after = payload.getJSONObject("after")
    val changes = JSONObject()
    (before.keys().asSequence() + after.keys().asSequence()).distinct().forEach { key ->
        if (before.opt(key)!=after.opt(key)) changes.put(key,
            JSONObject().put("before",before.opt(key) ?: JSONObject.NULL).put("after",after.opt(key) ?: JSONObject.NULL))
    }
    return revision to JSONObject().put("proposalId",row.id).put("fields",after)
        .put("changes",changes).put("fieldOrigins",payload.optJSONObject("fieldOrigins"))
}

/** 选择集合是目标约束，不能替代保存授权。普通文本不从选项标签推断目标。 */
internal fun SessionMessage.optionTargets(): List<QuestionTarget>? {
    if (actionKey==null) return null
    val response = JSONObject(payload ?: "{}")
    if (response.optString("type")!="option_selected") return null
    return QuestionTarget.read(response).takeIf { it.isNotEmpty() }
}

private fun List<QuestionTarget>.checkSelection(card: SessionInteraction, ids: Set<Long>) {
    require(all { it.interactionId==card.id && it.revision==card.revision }) {
        "选项所指内容已变化，请重新核实。"
    }
    require(map { it.proposalId }.toSet()==ids) { "请只调整本次选中的项目。" }
}
