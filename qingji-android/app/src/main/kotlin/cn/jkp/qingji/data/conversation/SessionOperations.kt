package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.AgentExecution
import cn.jkp.qingji.data.conversation.session.IntentEvent
import cn.jkp.qingji.data.conversation.session.OperationRejected
import cn.jkp.qingji.data.conversation.session.SessionExecution
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionStore
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.Touch
import cn.jkp.qingji.data.conversation.session.fingerprint
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun SessionState.batch(batchId: String) = proposals.values.filter { it.batchId == batchId }.sortedBy { it.id }

/** 已产生本轮提案、发出问题或取消过原卡的回合不能作为单纯读取重放。 */
internal fun SessionState.readingCapture(turn: SessionTurn) = turn.captureId!=null && turn.isV3 &&
    proposals.values.none { it.turnId==turn.id } && interactions.values.none {
        it.turnId==turn.id || it.batchId!=null && it.responseMessageId?.let { id -> messages[id]?.turnId }==turn.id
    }

/** 调用前由 SessionRuntime 结清已冻结的意图。只让尚未生成提案的原文归纳让出执行位。 */
internal suspend fun TurnRepository.interruptIn(tx: SessionTransaction, id: Long, byMessage: Boolean) {
    val turn = tx.state.turns[id]?.takeIf { it.status=="running" || !byMessage && it.deferredCaptureId!=null ||
        it.active && it.lastError!=null && tx.state.readingCapture(it) } ?: return
    val proposals = tx.state.proposals.values.filter { it.turnId == id }
    if (byMessage && turn.captureId != null && !turn.abortRequested && proposals.isEmpty() &&
        (turn.roundCount == 0 || tx.state.readingCapture(turn))) {
        // 原队列的 ID、原文、失败原因保持原样，联网恢复依然使用原有筛选条件。
        val reason = turn.lastError ?: "已暂停归纳，原文仍在待归纳队列。"
        val paused = checkpointIn(tx,turn,"waiting_user",emptyList(),error=reason,updateQueue=false)
        if (turn.roundCount>0) {
            // 不清零进度，防止被降级为独立录入。重建时重新读取，不能复用可能已过时的结果。
            val params = JSONObject(turn.params!!).put("deferredRead",true).put("autoEligible",false)
                .put("protocolAfter",tx.state.lastSeq)
            tx.record(paused.copy(params=params.toString(),noProgressSignature=null))
        }
    } else {
        val saved = proposals.any { it.status=="done" }
        checkpointIn(tx,turn,"terminal",emptyList(),abort=true,updateQueue=proposals.isEmpty(),
            error=if (saved) "已停止后续处理，已保存的记录保留。" else "已停止")
    }
}

/** 旧版本可能把追问或修改误送到待归纳队列。停止自动处理，保留同一条原话供手动继续。 */
internal suspend fun SessionRuntime.holdCapture(turn: SessionTurn, clock: TimeProvider): SessionTurn {
    change(turn.conversationId, clock) {
        require(state.activeTurn == turn && turn.status == "running" && turn.captureId != null && turn.roundCount == 0)
        val request = JSONObject().put("status","failed").put("hold",true)
            .put("reason","这次请求需要原对话。已保留原话，请核对后继续。")
        record(IntentEvent(UUID.randomUUID().toString(), "queue", turn.id, request.toString(), clock.nowMillis()))
    }
    return read(turn.conversationId) { it.turns.getValue(turn.id) }
}

private fun SessionState.checkDecision(batchId: String, selected: Set<Long>) {
    val decision = interactions.values.single { it.batchId == batchId }
    check(decision.decisionStatus == DecisionStatus.Confirmed && decision.responseKey != null)
    val response = JSONObject(requireNotNull(decision.response))
    check(response.getString("action") == InteractionAction.Confirm)
    val ids = response.getJSONArray("selected")
    check(ids.length() == selected.size && (0 until ids.length()).map { ids.getLong(it) }.toSet() == selected)
    checkV3Decision(decision,response,batch(batchId),selected)
}

internal fun SessionTransaction.freezeBatch(
    batchId: String, selected: Set<Long>, now: Long, undo: Boolean = false,
) {
    val rows = state.batch(batchId)
    val chosen = rows.filter { it.id in selected }
    require(chosen.size == selected.size && chosen.isNotEmpty())
    requireNotNull(state.turns[rows.first().turnId]).checkDraftVersions(rows)
    if (!undo) require(chosen.none { JSONObject(it.payload).has("pendingReminder") }) {
        "请先说明何时提醒，或告诉我不用提醒。"
    }
    if (!undo) require(chosen.none {
        val p = JSONObject(it.payload)
        p.has("titleReview") && p.getJSONObject("after").optString("title").isBlank()
    }) { "请先填写所选账目的标题" }
    if (undo) {
        require(chosen.all { it.status == "done" && now - requireNotNull(it.resolvedTime) in 0L until 5000L }) {
            "撤销已过期"
        }
    } else {
        require(rows.all { it.status == "placed" })
        state.checkDecision(batchId, selected)
    }
    val interaction = state.interactions.values.singleOrNull { it.batchId == batchId }
    when {
        undo -> recordAction(InteractionAction.Undo, now, rows.first().turnId, interaction)
        interaction?.executionStatus == ExecutionStatus.Failed ->
            recordAction(InteractionAction.Retry, now, rows.first().turnId, interaction)
    }
    val request = JSONObject().put("batch", batchId)
        .put("revision", interaction?.revision).put("response", interaction?.responseKey)
        .put("selected", JSONArray(chosen.map { it.requestId }))
        .put("payloads", JSONArray(chosen.map { it.payload.fingerprint() }))
    record(IntentEvent(UUID.randomUUID().toString(), if (undo) "undo" else "confirm",
        rows.first().turnId, request.toString(), now))
}

/** 与正常路径共用，恢复时只依赖文件中已冻结的操作和同一业务事务生成的凭据。 */
internal class SessionOperations(
    private val db: QingjiDatabase,
    private val clock: TimeProvider,
    report: (String) -> Unit,
) {
    private val business = SessionBusiness(db, clock)
    private val execution = SessionExecution(db, clock, report)

    suspend fun finish(handle: SessionStore.Handle) {
        val state = handle.state
        val intent = state.pending ?: return
        val request = JSONObject(intent.request)
        val turn = state.turns.getValue(requireNotNull(intent.turnId))
        JSONObject(turn.params ?: "{}").checkedProtocol()
        val queue = db.conversations()
        if (intent.kind == "defer" || intent.kind == "queue") {
            val reason = if (request.isNull("reason")) null else request.getString("reason")
            val capture = turn.captureId
            val status = request.getString("status")
            val text = if (capture != null) null else {
                val user = state.messages.values.last { it.turnId == turn.id && it.role == "user" && it.kind == "message" }
                state.bodies.read(listOf(user)).single().content.orEmpty()
            }
            execution.complete(handle, execute = {
                val now = clock.nowMillis()
                val id = if (capture != null) {
                    queue.captureStatus(capture, status, reason, now)
                    capture
                } else {
                    check(intent.kind == "defer")
                    queue.enqueue(CaptureQueueEntity(rawText = requireNotNull(text), source = "chat", status = status,
                        failReason = reason, createTime = now, updateTime = now))
                }
                id.toString()
            }, publish = { _, result ->
                if (intent.kind == "defer") {
                    val params = JSONObject(turn.params ?: "{}").put("capture", result.receipt!!.toLong())
                    record(turn.copy(params = params.toString(), status = "waiting_user", checkpointSeq = state.lastSeq,
                        lastError = "$reason，原文已保存至待归纳队列", updateTime = result.committedAt))
                    record(Touch(result.committedAt, result.committedAt))
                } else if (request.optBoolean("hold")) {
                    val params = JSONObject(requireNotNull(turn.params)).put("retiredCapture",requireNotNull(capture))
                    params.remove("capture")
                    record(turn.copy(params = params.toString(), status = "waiting_user", checkpointSeq = state.lastSeq,
                        lastError = requireNotNull(reason), updateTime = result.committedAt))
                    record(Touch(result.committedAt, result.committedAt))
                }
            }, reject = { _, _ -> error("队列写入未完成") })
            return
        }
        check(intent.kind == "confirm" || intent.kind == "undo")
        val batchId = request.getString("batch")
        val rows = state.batch(batchId)
        turn.checkDraftVersions(rows)
        val keys = request.getJSONArray("selected")
        val selected = (0 until keys.length()).map { i ->
            rows.single { it.requestId == keys.getString(i) }.also {
                check(it.payload.fingerprint() == request.getJSONArray("payloads").getString(i))
                check(it.turnId == turn.id)
            }
        }
        check(selected.isNotEmpty() && selected.distinctBy { it.id }.size == selected.size)
        val interaction = state.interactions.values.singleOrNull { it.batchId == batchId }
        check(interaction?.revision == request.optInt("revision").takeIf { request.has("revision") })
        check(interaction?.responseKey == request.optString("response").takeIf { request.has("response") })
        val undo = intent.kind == "undo"
        if (!undo) state.checkDecision(batchId, selected.map { it.id }.toSet())
        execution.complete(handle, execute = {
            val previous = db.activityEvents().latest()
            val result = JSONObject()
            try {
                if (undo) {
                    require(selected.all { it.status == "done" &&
                        clock.nowMillis() - requireNotNull(it.resolvedTime) in 0L until 5000L }) { "撤销已过期" }
                    selected.asReversed().forEach { business.undo(it) }
                } else {
                    check(turn.status == "waiting_user" && rows.all { it.status == "placed" })
                    selected.forEach { result.put(it.requestId, business.apply(it)) }
                    val capture = turn.captureId
                    if (capture != null) queue.captureStatus(capture, "parsed", null, clock.nowMillis())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is IllegalArgumentException && e !is IllegalStateException) throw e
                throw OperationRejected(e.message ?: "业务记录已经变化")
            }
            db.activityEvents().markAi(previous)
            result.toString()
        }, publish = { _, result ->
            if (undo) publishUndo(batchId, selected, result)
            else publishConfirmation(batchId, result.committedAt, JSONObject(requireNotNull(result.receipt)))
        }, reject = { _, reason ->
            localNote(turn.id, clock.nowMillis(), if (undo) "未能撤销，请核对最新记录。" else "本次操作未生效，请核对记录。")
            if (!undo && interaction != null) {
                val now=clock.nowMillis()
                // 明确回滚的补齐任务必须重新读取、重新选择。未知提交结果仍由 SessionExecution 恢复。
                if (JSONObject(interaction.definition).has("reviewQuery")) {
                    publishConfirmation(batchId,now,JSONObject())
                    record(state.turns.getValue(turn.id).copy(status="terminal"))
                }
                record(interaction.copy(executionStatus=ExecutionStatus.Failed,errorCode=reason,updatedTime=now))
            }
        })
    }

    private fun SessionTransaction.publishUndo(batchId: String, rows: List<SessionProposal>, result: AgentExecution) {
        val now = result.committedAt
        rows.forEach { record(it.copy(status = "undone", updateTime = now)) }
        val partial = state.batch(batchId).any { it.status == "done" }
        state.interactions.values.singleOrNull { it.batchId == batchId }?.let {
            record(it.copy(executionStatus = if (partial) ExecutionStatus.PartiallyUndone else ExecutionStatus.Undone,
                result = JSONObject().put("undone", rows.size).toString(), updatedTime = now, resolvedTime = now))
        }
        val note = if (rows.any { JSONObject(it.payload).has("titleReview") }) "已撤销标题补齐。" else "已撤销刚才的操作。"
        val payload = JSONObject().put("role", "assistant").put("content", "【历史回复】$note")
            .put("action", InteractionAction.Undo).put("batch", batchId)
        insert(SessionMessage(conversationId = state.id, turnId = rows.first().turnId, seq = 0,
            role = "assistant", kind = "undo_note", status = "complete", content = note, payload = payload.toString(),
            createTime = now, updateTime = now))
    }
}

// 只回传待办确认所需的字段。空串保留，表示用户在卡片上清除了原来的日期或时刻。
private val taskReceiptFields = arrayOf(
    "title", "startDate", "startTime", "dueDate", "dueTime", "startReminder", "dueReminder", "reminderPlan")

/** 取消时传空结果，与取消决定同一次文件提交。 */
internal fun SessionTransaction.publishConfirmation(batchId: String, now: Long, results: JSONObject, resume: Boolean = true) {
    val rows = state.batch(batchId)
    val turn = state.turns.getValue(requireNotNull(rows.first().turnId))
    val batch = JSONObject(rows.first().payload).getJSONArray("batch")
    for (row in rows) {
        val result = results.optJSONObject(row.requestId)
        val payload = JSONObject(row.payload)
        val status = if (result != null) "done" else "cancelled"
        val id = result?.getLong("id") ?: row.targetId
        val receipt = JSONObject().put("status", status).put("id", id)
        if (payload.checkedProtocol()==3) receipt.put("executed",result!=null).put("saved",result?.has("saved")==true)
            .put("targetType",row.targetType).put("operation",row.tool).put("proposalId",row.id)
            .put("committedAt",now.takeIf { result!=null })
        if (result != null) {
            if (result.has("token")) payload.put("token", result.getLong("token"))
            for (key in listOf("slotBefore","slotAfter")) result.optJSONObject(key)?.let { payload.put(key,it) }
            if (result.has("saved")) {
                val saved = result.getJSONObject("saved")
                payload.put("saved", saved)
                if (payload.checkedProtocol()==3) receipt.put("record",saved)
                // 原始工具参数早于用户编辑。正常确认与中断恢复都以同一笔事务的写后快照为准。
                if (row.targetType == "task" && (row.tool == "propose_task" || row.tool == "propose_edit")) {
                    receipt.put("saved_task", JSONObject(saved, taskReceiptFields))
                } else if (row.targetType == "entry" && row.tool != "propose_delete") {
                    receipt.put("saved_entry", JSONObject(saved, arrayOf("title", "note", "category", "amount", "type", "refund"))
                        .put("title",saved.opt("title") ?: JSONObject.NULL)
                        .put("note",saved.opt("note") ?: JSONObject.NULL)
                        .put("missing_title",saved.isNull("title") || saved.optString("title").isBlank()))
                }
            }
        }
        record(row.copy(status = status, targetId = id, payload = payload.toString(), resolvedTime = now, updateTime = now))
        batch.getJSONObject(payload.getInt("index")).put("content", receipt.toString())
    }
    if (turn.detachedDraft) draftReceipt(turn, rows, batch, now)
    else for (i in 1 until batch.length()) {
        val item = batch.getJSONObject(i)
        insert(SessionMessage(conversationId = state.id, turnId = turn.id, seq = 0,
            role = item.getString("role"), kind = "tool_call", status = "complete",
            toolCallId = item.opt("tool_call_id") as? String, payload = item.toString(),
            createTime = now, updateTime = now))
    }
    record(Touch(now, now))
    val params = if (turn.detachedDraft) JSONObject(turn.params!!).apply { remove("detachedBatch") }.toString() else turn.params
    record(turn.copy(status = if (resume) "running" else "terminal", roundCount = turn.roundCount + 1, checkpointSeq = state.lastSeq,
        lastError = null, params = params, updateTime = now))
    state.interactions.values.singleOrNull { it.batchId == batchId }?.let { interaction ->
        val accepted = results.length()
        val status = when (accepted) {
            0 -> ExecutionStatus.None
            rows.size -> ExecutionStatus.Succeeded
            else -> ExecutionStatus.PartiallySucceeded
        }
        val result = JSONObject().put("done", accepted).put("skipped", rows.size - accepted)
        record(interaction.copy(executionStatus = status, result = result.toString(), errorCode = null,
            resolvedTime = now, updatedTime = now))
    }
}
