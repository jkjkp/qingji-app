package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.Touch
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionType
import org.json.JSONArray
import org.json.JSONObject

/** 原卡是草稿的修订及决定依据，批次仍为业务执行单位。 */
data class PendingDraft(val card: SessionInteraction, val turn: SessionTurn, val rows: List<SessionProposal>) {
    val suspended get() = card.draftSuspended
}

internal fun SessionState.pendingDrafts(): List<PendingDraft> {
    val batches = proposals.values.filter { it.status == "placed" }.groupBy { it.batchId }
    return interactions.values.mapNotNull { card ->
        if (card.type != InteractionType.Proposal || card.decisionStatus != DecisionStatus.Pending ||
            card.batchId == null) return@mapNotNull null
        val turn = turns[card.turnId]?.takeIf { it.status == "waiting_user" } ?: return@mapNotNull null
        val rows = batches[card.batchId] ?: return@mapNotNull null
        if (rows.any { it.turnId != turn.id }) return@mapNotNull null
        PendingDraft(card,turn,rows)
    }
}

internal fun SessionState.requireDraft(expected: SessionInteraction, allowSuspended: Boolean = false): PendingDraft {
    val current = requireNotNull(interactions[expected.id]) { "原卡已不存在，请重新核实。" }
    require(expected.conversationId == id && current.batchId == expected.batchId &&
        expected.batchId != null && current.messageId == expected.messageId &&
        current.revision == expected.revision && current.turnId == expected.turnId &&
        current.decisionStatus == DecisionStatus.Pending) { "内容已更新，请再次核对。" }
    require(allowSuspended || !current.draftSuspended) { "请先回到原消息核对内容。" }
    val group = requireNotNull(current.batchId)
    val turn = requireNotNull(turns[current.turnId]) { "找不到原请求，请重新核实。" }
    val rows = batch(group)
    turn.checkDraftVersions(rows)
    require(turn.status == "waiting_user" && rows.isNotEmpty() && rows.all { it.turnId == turn.id && it.status == "placed" } &&
        interactions.values.count { it.batchId == group } == 1 && messages[current.messageId]?.turnId == turn.id &&
        (!turn.detachedDraft || JSONObject(turn.params!!).getString("detachedBatch") == group)) {
        "这条消息关联的操作已变化，请重新核实。"
    }
    return PendingDraft(current,turn,rows)
}

/** 回合与同批所有项目必须属于可识别的协议。旧记录在 payload 内没有单独的版本号。 */
internal fun SessionTurn.checkDraftVersions(rows: List<SessionProposal>) {
    val current = JSONObject(params ?: "{}").checkedProtocol()
    require(rows.all {
        val version = JSONObject(it.payload).checkedProtocol()
        it.turnId==id && it.conversationId==conversationId && (version==3)==(current==3)
    }) { "这些项目与当前操作的协议不一致，请重新核对。" }
}

class DraftConflict(message: String): IllegalStateException(message)

/** 确认前给出字段级冲突，实际业务事务仍会再核对完整快照。 */
internal suspend fun BusinessRecords.verifyDraft(rows: List<SessionProposal>) {
    for (item in rows) {
        val kind = requireNotNull(item.targetType)
        val data = JSONObject(item.payload)
        val id = item.targetId
        if (id != null) {
            val old = data.getJSONObject("before")
            val current = try { snapshot(kind,id) }
            catch (_: IllegalArgumentException) { throw IllegalArgumentException("原记录已删除，无法继续修改。") }
            verifyTargetVersion(kind,id,data,current)
            if (current.toString() != old.toString()) {
                val keys = (old.keys().asSequence() + current.keys().asSequence()).distinct()
                val key = keys.firstOrNull { it != "version" && old.opt(it)?.toString() != current.opt(it)?.toString() }
                val detail = key?.let {
                    if (it=="reminderPlan") return@let "，提醒设置已调整"
                    val field = draftLabel(it)
                    val before = old.optString(it).ifBlank { "空" }.take(32)
                    val after = current.optString(it).ifBlank { "空" }.take(32)
                    "，${field}从「$before」变为「$after」"
                }.orEmpty()
                throw DraftConflict("原记录已变化$detail，请核对后重新提议。")
            }
            if (item.tool == "propose_label") require(data.optLong("usage") == labelUsage(kind,id).toLong()) {
                "引用数量已变化，请核对后重新提议。"
            }
        }
        if (item.tool != "propose_delete" && item.tool != "propose_label")
            normalize(kind,data.getJSONObject("after"))
    }
}

/** 标签旧快照没有时间。新提案将读取时版本单独保存在授权范围内。 */
internal fun BusinessRecords.verifyTargetVersion(kind: String, id: Long, data: JSONObject, actual: JSONObject) {
    if (data.checkedProtocol()==3) require(data.exactLong("targetVersion")==targetVersion(kind,id,actual)) {
        "原记录已变化，请核对后重新提议。"
    }
}

private fun SessionTransaction.focus(card: SessionInteraction, suspended: Boolean, now: Long): SessionInteraction {
    val next = card.copy(blocking=false, updatedTime=now, revision=card.revision+1,
        definition=JSONObject(card.definition).put("suspended",suspended).toString())
    record(next)
    return next
}

internal fun SessionTransaction.parkOthers(keep: String, now: Long) {
    state.interactions.values.filter {
        it.batchId != null && it.batchId != keep && it.type == InteractionType.Proposal &&
            it.decisionStatus == DecisionStatus.Pending && !it.draftSuspended &&
            state.turns[it.turnId]?.detachedDraft == true
    }.forEach { focus(it,true,now) }
}

internal suspend fun SessionTransaction.switchDraft(
    expected: SessionInteraction, parked: Boolean, records: BusinessRecords, now: Long,
): SessionInteraction {
    val item = state.requireDraft(expected, allowSuspended=true)
    require(item.suspended != parked) { "这条回复已更新，请核对当前内容。" }
    if (!item.turn.detachedDraft) {
        require(parked && item.turn == state.activeTurn)
        detach(item.turn, item.rows, now)
    }
    if (!parked) {
        records.verifyDraft(item.rows)
        parkOthers(requireNotNull(item.card.batchId),now)
    }
    record(Touch(now,now))
    return focus(item.card,parked,now)
}

/** 旧版等待中的提案在切换话题时转换。只消费原批次，不能拿新消息补旧的工具结果。 */
internal fun SessionTransaction.detach(turn: SessionTurn, rows: List<SessionProposal>, now: Long): SessionTurn {
    turn.checkDraftVersions(rows)
    val group = requireNotNull(rows.first().batchId)
    require(!turn.detachedDraft && state.activeTurn == turn && turn.status=="waiting_user")
    val batch = JSONObject(rows.first().payload).getJSONArray("batch")
    val calls = batch.getJSONObject(0).getJSONArray("tool_calls")
    val indexes = rows.associateBy { JSONObject(it.payload).getInt("index") }
    require(indexes.size==rows.size && indexes.keys.all { it in 1 until batch.length() } &&
        calls.length()+1==batch.length()) { "原提案不完整，请核实后重新发起。" }
    val seen = mutableSetOf<String>()
    for (i in 1 until batch.length()) {
        val result = batch.getJSONObject(i)
        val key = result.getString("tool_call_id")
        require(key.isNotBlank() && seen.add(key) && result.getString("role")=="tool" &&
            calls.getJSONObject(i-1).getString("id")==key) { "工具调用与结果不匹配，请重新核实。" }
        indexes[i]?.let { row ->
            result.put("content", JSONObject().put("status","pending").put("saved",false)
                .put("request_id",row.requestId).toString())
        }
        insert(SessionMessage(conversationId=state.id, turnId=turn.id, seq=0, role="tool", kind="tool_call",
            status="complete", toolCallId=key, payload=result.toString(), createTime=now, updateTime=now))
    }
    val params = JSONObject(turn.params ?: "{}").put("detachedBatch",group)
    if (params.optInt("draftProtocol")<2) params.put("draftProtocol",2)
    return turn.copy(params=params.toString(),checkpointSeq=state.lastSeq).also(::record)
}

/** 成功与取消产生本地事实。原调用已返回 pending，禁止在后续消息中重复回填 tool_call_id。 */
internal fun SessionTransaction.draftReceipt(turn: SessionTurn, rows: List<SessionProposal>, batch: JSONArray, now: Long) {
    val receipts = JSONArray(rows.map {
        val result = batch.getJSONObject(JSONObject(it.payload).getInt("index"))
        JSONObject(result.getString("content")).put("request_id",it.requestId)
    })
    val fact = JSONObject().put("role","assistant").put("content","【本机执行结果】$receipts")
    insert(SessionMessage(conversationId=state.id, turnId=turn.id, seq=0, role="assistant", kind="draft_receipt",
        status="complete", payload=fact.toString(), createTime=now, updateTime=now))
}
