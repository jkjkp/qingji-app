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

    /** 放弃等待中的回合：协议上补一条已取消的工具结果后直接收尾。 */
    suspend fun finish(turn: SessionTurn) = turns.checkpoint(turn,"terminal")

    /**
     * 模型调用 ask_user 提问：先落这条 assistant(tool_calls)，再登记问卡，工具结果等用户回答后回填。
     * 题目或选项不可用时返回 null，由调用方按错误结果继续，避免回合卡在没有任何交互的等待态。
     */
    suspend fun ask(turn: SessionTurn, call: ToolCallInput, assistant: JSONObject): SessionTurn? {
        val args = runCatching { JSONObject(call.arguments) }.getOrNull() ?: return null
        val question = args.optString("question").trim()
        val raw = args.optJSONArray("options") ?: return null
        val labels = (0 until raw.length()).map { raw.optString(it).trim() }.filter { it.isNotEmpty() }
        if (question.isEmpty() || labels.size !in 2..4) return null
        val options = interactions.prepareOptions(question,labels) ?: return null
        return storage.change(turn.conversationId, clock) {
            val waiting = turns.checkpointIn(this, turn,"waiting_user",listOf(JSONObject(assistant.toString())),rounds=0)
            val message = requireNotNull(state.messages.values.lastOrNull { it.turnId == turn.id && it.role == "assistant" }) { "问卡没有可挂载的消息" }
            interactions.createAsk(this,message,call.id,question,options)
            waiting
        }
    }

    suspend fun answer(turn: SessionTurn, toolCallId: String, label: String): SessionTurn =
        turns.checkpoint(turn,"running",listOf(JSONObject().put("role","tool").put("tool_call_id",toolCallId)
            .put("content",JSONObject().put("status","answered").put("answer",label).toString())),rounds=1)
    suspend fun waiting(cid: String, id: Long) = ofTurn(cid, id).any { it.status == "placed" }

    /** 首次准备只读，不在会话锁内请求模型。写入前根据当时的配置、业务状态和来源重新准备。 */
    suspend fun automaticCandidate(turn: SessionTurn, calls: List<ToolCallInput>, batch: List<JSONObject>): ProposalReview? {
        val call = calls.singleOrNull() ?: return null
        if (call.name !in directTools) return null
        return storage.change(turn.conversationId,clock) {
            val preparation = DraftPreparation(records,state,turn,clock.nowMillis())
            if (!preparation.v3) return@change null
            state.checkProposalCalls(turn,calls,batch)
            val args = JSONObject(batch[1].getString("content")).optJSONObject("draft") ?: return@change null
            val row = try {
                preparation.prepare(call,args,0,"",mutableSetOf())
            } catch (failure: Exception) {
                if (!failure.invalidProposal()) throw failure
                return@change null
            }
            state.reviewFor(turn,call,row,preparation.original,alwaysConfirm)
        }
    }

    suspend fun changeProposal(turn: SessionTurn, call: ToolCallInput, args: JSONObject, assistant: JSONObject): SessionTurn =
        storage.change(turn.conversationId,clock) {
            changeProposal(turn,call,args,assistant,records,turns,clock.nowMillis())
        }

    suspend fun place(turn: SessionTurn, calls: List<ToolCallInput>, batch: List<JSONObject>,
                      period: String? = null, expected: JSONObject? = null,
                      review: JSONObject? = null, candidates: Map<Long,JSONObject> = emptyMap(),
                      origins: Map<String,String> = emptyMap(), question: String? = null,
                      autoReview: ProposalReview? = null): SessionTurn? = storage.change(turn.conversationId, clock) {
        val now = clock.nowMillis()
        val preparation = DraftPreparation(records,state,turn,now)
        val detached = preparation.protocol >= 2
        val v3 = preparation.v3
        if (v3) {
            state.checkProposalCalls(turn,calls,batch)
            state.v3ProposalScope(turn,null)
        }
        val group = UUID.randomUUID().toString()
        val seen = mutableSetOf<String>()
        val rows = calls.mapIndexedNotNull { index,call ->
            val result = batch[index+1]
            val args = JSONObject(result.getString("content")).optJSONObject("draft") ?: return@mapIndexedNotNull null
            if (call.name != "complete_task" && !call.name.startsWith("propose_")) return@mapIndexedNotNull null
            try {
                val row = preparation.prepare(call,args,index,group,seen,period?.takeIf { calls.size==1 },expected,review,candidates,origins)
                result.put("content", JSONObject().put("request_id",row.requestId).toString())
                row
            } catch (e: Exception) {
                if (!e.invalidProposal()) throw e
                val reason = if (e is ScheduleOrderConflict || v3 && e is IllegalArgumentException) e.message ?: "请核对操作参数。" else "记录不存在、重复或参数无效，请核实"
                result.put("content",JSONObject().put("error",reason).toString())
                null
            }
        }
        if (rows.isEmpty() || (review!=null && (rows.size!=calls.size ||
            rows.map { it.targetId }.toSet()!=candidates.keys))) return@change null
        val single = rows.singleOrNull()
        val auto = if (v3) {
            if (rows.size!=calls.size) {
                rejectBatch(batch,rows,"部分操作无效，请重新核实整组请求。")
                return@change null
            }
            val eligible = if (single!=null && autoReview!=null && review==null)
                state.reviewFor(turn,calls.single(),single,preparation.original,alwaysConfirm) else null
            if (rows.any { it.tool=="complete_task" } && (eligible==null || !eligible.matches(autoReview))) {
                rejectBatch(batch,rows,"无法核实完成操作的授权或具体待办。")
                return@change null
            }
            eligible?.matches(autoReview)==true
        } else single!=null && calls.size==1 && legacyAuthorization(single,preparation.original,alwaysConfirm)
        if (v3) batch.first().takeQuestionResponse()?.let { respondToQuestion(turn,it,now) }
        rows.forEachIndexed { i,row ->
            insert(if (i == 0) row.copy(payload=JSONObject(row.payload).put("batch",JSONArray(batch)).toString()) else row)
        }
        val owner = JSONObject(batch.first().toString())
        if (v3) owner.put("content","")
        if (question!=null && !auto) owner.put("content",question)
        val checkpoint = turns.checkpointIn(this,turn,"waiting_user",listOf(owner),rounds=0,updateQueue=false)
        val message = requireNotNull(state.messages.values.lastOrNull { it.turnId == turn.id && it.role == "assistant" }?.id) { "确认卡没有可挂载的消息" }
        // 与原卡锚点及工具结果同一文件事务。旧格式继续等到决定时才回填。
        val waiting = if (detached) detach(checkpoint,state.batch(group),now) else checkpoint
        val interaction = interactions.createProposal(this,message,"p0",group,state.batch(group))
        if (!detached) interactions.supersedePending(this,group,interaction.id)
        else if (!v3) parkOthers(group,now)
        if (!auto) {
            if (turn.captureId != null) {
                record(IntentEvent(UUID.randomUUID().toString(), "queue", turn.id,
                    JSONObject().put("status", "parsed").toString(), now))
            }
            return@change waiting
        }
        val saved = state.batch(group).single()
        val response = JSONObject().put("action","CONFIRM").put("source","auto")
            .put("revision",interaction.revision).put("selected", JSONArray(listOf(saved.id)))
        if (v3) response.put("reviewedInput",requireNotNull(autoReview).messageId)
        record(interaction.copy(decisionStatus = DecisionStatus.Confirmed, executionStatus = ExecutionStatus.Queued,
            response = response.toString(), responseKey = UUID.randomUUID().toString(), answeredTime = now, updatedTime = now))
        freezeBatch(group, setOf(saved.id), now)
        waiting
    }?.let { turns.turn(it.conversationId, it.id) }

    suspend fun revise(row: SessionProposal, fields: Map<String,String>) = storage.change(row.conversationId, clock) {
        reviseDraft(row, fields, records, interactions, clock.nowMillis())
    }

    suspend fun revise(card: SessionInteraction, row: SessionProposal, fields: Map<String,String>) =
        storage.change(card.conversationId,clock) {
            require(row in state.requireDraft(card).rows) { "内容已经变化，请核对后再编辑。" }
            if (fields.keys==setOf("convertTo")) {
                val changed = state.requireDraft(card).convertNewRecord(row,fields.getValue("convertTo"),records,clock.nowMillis())
                record(changed)
                interactions.refreshSummary(this,changed)
            } else reviseDraft(row,fields,records,interactions,clock.nowMillis())
        }

    suspend fun pendingDrafts(cid: String) = storage.read(cid) { it.pendingDrafts() }
    suspend fun suspendDraft(card: SessionInteraction) =
        storage.change(card.conversationId,clock) { switchDraft(card,true,records,clock.nowMillis()) }

    suspend fun restoreDraft(card: SessionInteraction) =
        storage.change(card.conversationId,clock) { switchDraft(card,false,records,clock.nowMillis()) }

    internal suspend fun respondToDraft(card: SessionInteraction, raw: String, mode: String, edit: String,
        field: String?, itemId: Long?) = storage.change(card.conversationId,clock) {
        respondToDraft(card,raw,mode,edit,field,itemId,records,interactions,clock.nowMillis())
    }

    suspend fun followUpDraft(card: SessionInteraction, text: String) = storage.change(card.conversationId,clock) {
        amendPending(state.requireDraft(card).turn,text,records,interactions,clock.nowMillis())
    }

    suspend fun patchDraft(card: SessionInteraction, fields: Map<String,String>, sourceMessageId: Long,
        ownerTurn: SessionTurn, origins: Map<String,String> = emptyMap()): SessionInteraction =
        storage.change(card.conversationId,clock) {
            require(!ownerTurn.isV3 && !state.requireDraft(card).turn.isV3) { "请使用当前对话的修改方式。" }
            val target = JSONObject(ownerTurn.params ?: "{}").optJSONObject("draftTarget")
            require(target!=null && target.optLong("id")==card.id && target.optInt("revision")==card.revision &&
                target.optLong("messageId")==card.messageId && target.optString("batch")==card.batchId) { "引用已失效，请核对最新内容。" }
            val source = state.messages[sourceMessageId]
            require(state.activeTurn == ownerTurn && ownerTurn.status == "running" &&
                source?.turnId == ownerTurn.id && source.role == "user") { "本轮请求已变化，请重新核实。" }
            val row = state.requireDraft(card).rows.singleOrNull() ?: error("请在卡片上选择具体项目。")
            records.verifyDraft(listOf(row))
            reviseDraft(row,fields,records,interactions,clock.nowMillis(),sourceMessageId=sourceMessageId,
                origins=origins,source="model",feedbackTurn=ownerTurn.id)
            state.interactions.getValue(card.id)
        }

    suspend fun followUp(turn: SessionTurn, text: String) = storage.change(turn.conversationId, clock) {
        amendPending(turn, text, records, interactions, clock.nowMillis())
    }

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

    suspend fun abandon(cid: String) = storage.change(cid, clock) {
        val turn = state.activeTurn?.takeIf { it.status == "waiting_user" } ?: return@change
        val batch = state.proposals.values.firstOrNull { it.turnId == turn.id && it.status == "placed" }?.batchId
            ?: return@change
        publishConfirmation(batch, clock.nowMillis(), JSONObject())
        interactions.supersedePending(this, "", null)
        state.batch(batch).forEach { record(it.copy(status = "superseded")) }
        record(state.turns.getValue(turn.id).copy(status = "terminal"))
    }

    suspend fun undo(cid: String, batchId: String, only: Long? = null) = storage.change(cid, clock) {
        val ids = state.batch(batchId).filter { it.status == "done" && (only == null || it.id == only) }
            .map { it.id }.toSet()
        require(ids.isNotEmpty()) { "撤销已过期" }
        freezeBatch(batchId, ids, clock.nowMillis(), undo = true)
    }
}
