package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.IntentEvent
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider
import org.json.*
import java.util.UUID

class ProposalRepository(private val db: QingjiDatabase,private val clock: TimeProvider = SystemTimeProvider,
                         private val alwaysConfirm: suspend () -> Boolean = { true }) {
    private val storage = db.sessions
    private val turns = TurnRepository(db,clock)
    private val interactions = InteractionRepository(db,clock)
    private val records = BusinessRecords(db,clock)

    fun committed(cid: String) = storage.observe(cid, emptyList()) { s ->
        s.proposals.values.filter { it.status == "done" }
            .sortedWith(compareByDescending<SessionProposal> { it.resolvedTime }.thenByDescending { it.id })
    }
    fun cards(cid: String, id: Long) = storage.observe(cid, emptyList()) { s ->
        s.proposals.values.filter { it.turnId == id && it.status == "placed" }
    }
    suspend fun byBatch(cid: String, batch: String) = storage.read(cid) { it.batch(batch) }
    suspend fun ofTurn(cid: String, id: Long) = storage.read(cid) { s -> s.proposals.values.filter { it.turnId == id } }

    suspend fun waiting(cid: String, id: Long) = ofTurn(cid, id).any { it.status == "placed" }

    /** 首次准备只读，不在会话锁内请求模型。写入前根据当时的配置、业务状态和来源重新准备。 */
    suspend fun automaticCandidate(turn: SessionTurn, calls: List<ToolCallInput>, batch: List<JSONObject>, independentReview: Boolean = false): ProposalReview? {
        val call = calls.singleOrNull() ?: return null
        if (call.name !in directTools) return null
        return storage.change(turn.conversationId,clock) {
            val preparation = DraftPreparation(records,state,turn,clock.nowMillis())
            state.checkProposalCalls(turn,calls,batch)
            val args = JSONObject(batch[1].getString("content")).optJSONObject("draft") ?: return@change null
            val row = try {
                preparation.prepare(call,args,0,"",mutableSetOf())
            } catch (failure: Exception) {
                if (!failure.invalidProposal()) throw failure
                return@change null
            }
            state.reviewFor(turn,call,row,preparation.original,independentReview,alwaysConfirm)
        }
    }

    internal suspend fun prepareCurrency(turn: SessionTurn, args: JSONObject, proposalId: Long? = null) {
        if (!args.has("currency") && !args.has("originalAmount") && !args.has("occurred")) return
        val existing = when {
            proposalId != null -> storage.read(turn.conversationId) {
                it.proposals[proposalId]?.let { row -> JSONObject(row.payload).getJSONObject("after") }
            }
            args.optString("kind") == "entry" && args.has("id") ->
                records.ledger.findEntry(args.getLong("id"))?.let { row ->
                    (row.fxSnapshot?.let(::JSONObject) ?: JSONObject()).put("timestamp",row.occurredTime)
                }
            else -> null
        }
        records.prepareFx(args,existing,turn.createTime)
    }

    internal suspend fun reviewCard(turn: SessionTurn, call: ToolCallInput, owner: JSONObject, approved: Set<Long>) =
        storage.change(turn.conversationId,clock) {
            reviewProposal(turns,records,turn,call,owner,approved,clock.nowMillis())
        }.let { turns.turn(it.conversationId,it.id) }

    suspend fun changeProposal(turn: SessionTurn, call: ToolCallInput, args: JSONObject, assistant: JSONObject): SessionTurn =
        storage.change(turn.conversationId,clock) {
            changeProposal(turn,call,args,assistant,records,turns,clock.nowMillis())
        }

    suspend fun place(turn: SessionTurn, calls: List<ToolCallInput>, batch: List<JSONObject>,
                      review: JSONObject? = null, candidates: Map<Long,JSONObject> = emptyMap(),
                      question: String? = null,
                      autoReview: ProposalReview? = null, extra: Pair<ToolCallInput,JSONObject>? = null): SessionTurn? = storage.change(turn.conversationId, clock) {
        val now = clock.nowMillis()
        val preparation = DraftPreparation(records,state,turn,now)
        preparation.questionId = batch.first().optJSONObject("pendingQuestionResponse")
            ?.takeIf { it.optString("status") == "answered" }?.optLong("interactionId")
        state.checkProposalCalls(turn,calls,batch)
        state.proposalScope(turn,null)
        val group = UUID.randomUUID().toString()
        val seen = mutableSetOf<String>()
        val rows = calls.mapIndexedNotNull { index,call ->
            val result = batch[index+1]
            val args = JSONObject(result.getString("content")).optJSONObject("draft") ?: return@mapIndexedNotNull null
            if (call.name != "complete_task" && !call.name.startsWith("propose_")) return@mapIndexedNotNull null
            try {
                val row = preparation.prepare(call,args,index,group,seen,review,candidates)
                result.put("content", JSONObject().put("request_id",row.requestId).toString())
                row
            } catch (e: Exception) {
                if (!e.invalidProposal()) throw e
                val reason = if (e is ScheduleOrderConflict || e is IllegalArgumentException) e.message ?: "请核对操作参数。" else "记录不存在、重复或参数无效，请核实"
                result.put("content",JSONObject().put("error",reason).toString())
                null
            }
        }
        if (rows.isEmpty() || (review!=null && (rows.size!=calls.size ||
            rows.map { it.targetId }.toSet()!=candidates.keys))) return@change null
        val single = rows.singleOrNull()
        val auto = run {
            if (rows.size!=calls.size) {
                rejectBatch(batch,rows,"部分操作无效，请重新核实整组请求。")
                return@change null
            }
            val eligible = if (single!=null && autoReview!=null && review==null)
                state.reviewFor(turn,calls.single(),single,preparation.original,true,alwaysConfirm) else null
            if (rows.any { it.tool=="complete_task" } && (eligible==null || !eligible.matches(autoReview))) {
                rejectBatch(batch,rows,"无法核实完成操作的授权或具体待办。")
                return@change null
            }
            eligible?.matches(autoReview)==true
        }
        batch.first().takeQuestionResponse()?.let { respondToQuestion(turn,it,now) }
        rows.forEachIndexed { i,row ->
            insert(if (i == 0) row.copy(payload=JSONObject(row.payload).put("batch",JSONArray(batch)).toString()) else row)
        }
        val owner = JSONObject(batch.first().toString())
        owner.put("content","")
        if (question!=null && !auto) owner.put("content",question)
        val checkpoint = turns.checkpointIn(this,turn,"waiting_user",listOf(owner),rounds=0,updateQueue=false)
        val message = requireNotNull(state.messages.values.lastOrNull { it.turnId == turn.id && it.role == "assistant" }?.id) { "确认卡没有可挂载的消息" }
        val waiting = detach(checkpoint,state.batch(group),now)
        val interaction = interactions.createProposal(this,message,"p0",group,state.batch(group))
        if (!auto) {
            if (turn.captureId != null) {
                record(IntentEvent(UUID.randomUUID().toString(), "queue", turn.id,
                    JSONObject().put("status", "parsed").toString(), now))
            }
            if (extra!=null) {
                require(calls.all { it.name in setOf("propose_task","propose_entry","propose_idea") })
                return@change interactions.questions.publish(this,turns,waiting,extra.first,extra.second)
            }
            return@change waiting
        }
        val saved = state.batch(group).single()
        val response = JSONObject().put("action","CONFIRM").put("source","auto")
            .put("revision",interaction.revision).put("selected", JSONArray(listOf(saved.id)))
        response.put("reviewedInput",requireNotNull(autoReview).messageId)
        record(interaction.copy(decisionStatus = DecisionStatus.Confirmed, executionStatus = ExecutionStatus.Queued,
            response = response.toString(), responseKey = UUID.randomUUID().toString(), answeredTime = now, updatedTime = now))
        freezeBatch(group, setOf(saved.id), now)
        waiting
    }?.let { turns.turn(it.conversationId, it.id) }

    suspend fun revise(row: SessionProposal, fields: Map<String,String>) = storage.change(row.conversationId, clock) {
        reviseDraft(row, fields, records, interactions, clock.nowMillis())
    }

    suspend fun revise(card: SessionInteraction, row: SessionProposal, fields: Map<String,String>) {
        val retry = fields == mapOf("retryRate" to "true")
        val changes = if (retry) {
            val before = JSONObject(row.payload).getJSONObject("after")
            require(row.targetType == "entry" && before.optBoolean("fxPending")) { "这笔账已变化，请核对原卡。" }
            mapOf("originalAmount" to before.getString("originalAmount"))
        } else fields
        if (row.targetType=="entry") {
            val before = JSONObject(row.payload).getJSONObject("after")
            records.prepareFx(JSONObject(changes),before,clock.nowMillis())
        }
        storage.change(card.conversationId,clock) {
            require(row in state.requireDraft(card).rows) { "内容已经变化，请核对后再编辑。" }
            if (fields.keys==setOf("convertTo")) {
                val changed = state.requireDraft(card).convertNewRecord(row,fields.getValue("convertTo"),records,clock.nowMillis())
                record(changed)
                interactions.refreshSummary(this,changed)
            } else reviseDraft(row,changes,records,interactions,clock.nowMillis(),
                source = if (retry) "default" else "manual")
        }
    }

    suspend fun pendingDrafts(cid: String) = storage.read(cid) { it.pendingDrafts() }
    suspend fun suspendDraft(card: SessionInteraction) =
        storage.change(card.conversationId,clock) { switchDraft(card,true,records,clock.nowMillis()) }

    suspend fun restoreDraft(card: SessionInteraction) =
        storage.change(card.conversationId,clock) { switchDraft(card,false,records,clock.nowMillis()) }

    suspend fun current(row: SessionProposal): JSONObject? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val id = row.targetId ?: return@withContext null
        try {
            records.snapshot(requireNotNull(row.targetType), id)
        } catch (_: IllegalArgumentException) { null }
    }

    suspend fun resolve(cid: String, batchId: String, selected: Set<Long>): SessionTurn {
        val id = storage.change(cid, clock) {
            val rows = state.batch(batchId)
            val turn = state.turns.getValue(requireNotNull(rows.first().turnId))
            if (rows.any { it.status == "placed" }) {
                check(turn.status == "waiting_user")
                val interaction = state.interactions.values.single { it.batchId == batchId }
                if (interaction.decisionStatus == DecisionStatus.Pending) {
                    val action = if (selected.isEmpty()) InteractionAction.Cancel else InteractionAction.Confirm
                    interactions.decideIn(this, interaction.id, action, selected, interaction.revision, null, "button")
                } else {
                    check(interaction.decisionStatus == DecisionStatus.Confirmed)
                    check(interaction.executionStatus == ExecutionStatus.Failed)
                    require(state.activeTurn == null || state.activeTurn == turn) { "请等待本轮结束。" }
                    freezeBatch(batchId, selected, clock.nowMillis())
                }
            }
            turn.id
        }
        return turns.turn(cid, id)
    }

    suspend fun undo(cid: String, batchId: String, only: Long? = null) = storage.change(cid, clock) {
        val ids = state.batch(batchId).filter { it.status == "done" && (only == null || it.id == only) }
            .map { it.id }.toSet()
        require(ids.isNotEmpty()) { "撤销已过期" }
        freezeBatch(batchId, ids, clock.nowMillis(), undo = true)
    }
}
