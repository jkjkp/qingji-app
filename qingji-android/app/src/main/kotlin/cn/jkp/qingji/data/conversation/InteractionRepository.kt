package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import cn.jkp.qingji.domain.interaction.InteractionType
import cn.jkp.qingji.domain.interaction.LocalWidget
import cn.jkp.qingji.domain.interaction.ReplyFact
import cn.jkp.qingji.domain.interaction.replyText
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 交互的决定过程。事务 A 只保存「用户决定了什么」，业务写入留给 [ProposalRepository.resolve]，
 * 保证用户决定先落库、再执行依赖该决定的业务操作。
 */
class InteractionRepository(private val db: QingjiDatabase, private val clock: TimeProvider = SystemTimeProvider) {
    private val storage = db.sessions
    internal val questions = QuestionRepository(db, clock)
    fun observeConversation(cid: String) = storage.observe(cid, emptyList()) { it.interactions.values.toList() }
    suspend fun of(cid: String, message: Long) = storage.read(cid) { s -> s.interactions.values.filter { it.messageId == message } }
    suspend fun find(cid: String, id: Long) = storage.read(cid) { it.interactions[id] }
    suspend fun pending(cid: String) = storage.read(cid) { s -> s.interactions.values.filter { it.decisionStatus == DecisionStatus.Pending } }
    suspend fun byBatch(cid: String, batch: String) = storage.read(cid) { s -> s.interactions.values.filter { it.batchId == batch } }
    suspend fun byTurn(cid: String, turn: Long) = storage.read(cid) { s -> s.interactions.values.filter { it.turnId == turn } }

    private fun closeBlocking(tx: SessionTransaction, now: Long) {
        tx.state.interactions.values.filter { it.decisionStatus == DecisionStatus.Pending && it.blocking }
            .forEach { tx.record(it.copy(decisionStatus = DecisionStatus.Superseded, updatedTime = now)) }
    }

    fun facts(row: SessionInteraction): List<ReplyFact> = runCatching {
        val items = JSONObject(row.definition).optJSONArray("items") ?: JSONArray()
        (0 until items.length()).map { index ->
            val item = items.getJSONObject(index)
            ReplyFact(item.optString("tool"), item.optString("targetType").ifBlank { null }, item.optString("action").ifBlank { null })
        }
    }.getOrDefault(emptyList())

    /** 提案落库后创建确认交互；同一消息内按 block_id 顺序渲染。 */
    internal fun createProposal(tx: SessionTransaction, message: Long, blockId: String, batch: String, rows: List<SessionProposal>): SessionInteraction {
        val now = clock.nowMillis()
        val definition = JSONObject().put("operation", rows.first().tool)
            .put("reviewQuery",JSONObject(rows.first().payload).optJSONObject("titleReview"))
            .put("items", JSONArray(rows.map {
            JSONObject().put("proposalId", it.id).put("tool", it.tool)
                .put("targetType", it.targetType.orEmpty()).put("targetId", it.targetId ?: 0L)
                .put("action", JSONObject(it.payload).optString("action"))
                .reviewSnapshot(it)
        }))
        return SessionInteraction(
            conversationId = rows.first().conversationId, turnId = rows.first().turnId, messageId = message,
            blockId = blockId, type = InteractionType.Proposal, blocking = tx.state.turns[rows.first().turnId]?.detachedDraft != true,
            decisionStatus = DecisionStatus.Pending, executionStatus = ExecutionStatus.None,
            batchId = batch, definition = definition.toString(), createdTime = now, updatedTime = now,
        ).let { it.copy(id = tx.insert(it)) }
    }

    /** 问的是账目类别时，选项必须来自真实类别。 */
    private fun aboutCategory(question: String) =
        question.contains("类别") || question.contains("分类") || question.contains("哪一类")

    /** 校验并收敛选项：类别问题只留真实类别，过滤后不足两个返回 null。 */
    suspend fun prepareOptions(question: String, labels: List<String>): List<String>? {
        if (!aboutCategory(question)) return labels.takeIf { it.size >= 2 }
        val names = runCatching {
            db.ledgerCategories().observeAll().first().filterNot { it.isDeleted }.map { it.name }
        }.getOrDefault(emptyList())
        if (names.isEmpty()) return labels.takeIf { it.size >= 2 }
        return labels.filter { it in names }.takeIf { it.size >= 2 }
    }

    /** 登记模型通过 ask_user 工具提出的问卡；toolCallId 用于回答后回填工具结果。 */
    internal fun createAsk(tx: SessionTransaction, message: SessionMessage, toolCallId: String, question: String,
                          options: List<String>): SessionInteraction {
        val now = clock.nowMillis()
        val definition = JSONObject().put("question", question).put("toolCallId", toolCallId)
            .put("allowCustomInput", true)
            .put("options", JSONArray(options.mapIndexed { index, label ->
                JSONObject().put("id", "o$index").put("label", label)
            }))
        closeBlocking(tx, now)
        val row = SessionInteraction(
            conversationId = message.conversationId, turnId = message.turnId, messageId = message.id,
            blockId = "w0", type = InteractionType.Choice, blocking = true,
            decisionStatus = DecisionStatus.Pending, executionStatus = ExecutionStatus.None,
            definition = definition.toString(), createdTime = now, updatedTime = now,
        )
        return row.copy(id = tx.insert(row))
    }

    private suspend fun filteredCategories(options: List<LocalWidget.Option>): List<LocalWidget.Option> {
        val names = runCatching {
            db.ledgerCategories().observeAll().first().filterNot { it.isDeleted }.map { it.name }
        }.getOrDefault(emptyList())
        if (names.isEmpty()) return options
        return options.filter { it.label in names }
    }

    /**
     * 保存 Agent 消息时登记正文里的本地组件。解析失败不建交互，正文照常作为普通文字展示。
     * 同一会话只允许一个生效的阻塞式交互，新的会取代旧的。
     */
    internal suspend fun registerWidgets(tx: SessionTransaction, message: SessionMessage): List<SessionInteraction> {
        if (tx.state.turns[message.turnId].usesQuestionProtocol() || message.hasQuestionProtocol()) return emptyList()
        val parsed = LocalWidget.parseAny(message.content) ?: return emptyList()
        val widget = parsed.widget
        val now = clock.nowMillis()
        val definition: JSONObject
        val type: String
        when (widget) {
            is LocalWidget.Choice -> {
                // 类别问题只允许出现真实存在的类别，避免点了不存在的选项后再被追问。
                val options = if (aboutCategory(widget.question)) filteredCategories(widget.options) else widget.options
                if (options.size < 2) return emptyList()
                type = InteractionType.Choice
                definition = JSONObject().put("question", widget.question)
                    .put("allowCustomInput", widget.allowCustomInput)
                    .put("options", JSONArray(options.map { JSONObject().put("id", it.id).put("label", it.label) }))
            }
            is LocalWidget.Input -> {
                type = InteractionType.Input
                definition = JSONObject().put("question", widget.question)
                    .put("fields", JSONArray(widget.fields.map {
                        JSONObject().put("key", it.key).put("label", it.label).put("kind", it.kind)
                            .put("options", JSONArray(it.options.map { option -> option.label }))
                    }))
            }
            is LocalWidget.QuickReply -> {
                type = InteractionType.QuickReply
                definition = JSONObject().put("items", JSONArray(widget.items.map {
                    JSONObject().put("id", it.id).put("label", it.label)
                }))
            }
        }
        val blocking = type != InteractionType.QuickReply
        definition.put("raw", message.content)
        if (blocking) closeBlocking(tx, now)
        val row = SessionInteraction(
            conversationId = message.conversationId, turnId = message.turnId, messageId = message.id,
            blockId = "w0", type = type, blocking = blocking,
            decisionStatus = DecisionStatus.Pending, executionStatus = ExecutionStatus.None,
            definition = definition.toString(), createdTime = now, updatedTime = now,
        )
        return listOf(row.copy(id = tx.insert(row)))
    }

    /**
     * 事务 A：校验归属、状态与版本，保存用户回复消息并冻结最终决定。
     * 首次决定由 [SessionInteraction.responseKey] 唯一约束与条件更新共同保证只消费一次。
     */
    suspend fun decide(cid: String, id: Long, action: String, selected: Set<Long>, revision: Int,
                       answer: String?, source: String = "button", expected: SessionInteraction? = null): SessionInteraction = storage.change(cid, clock) {
        if (expected!=null) require(expected.conversationId==cid && expected.id==id &&
            expected.messageId==state.interactions[id]?.messageId && expected.batchId==state.interactions[id]?.batchId) {
            "这条消息不属于当前对话，或内容已经变化。"
        }
        decideIn(this, id, action, selected, revision, answer, source)
    }

    internal suspend fun decideIn(tx: SessionTransaction, id: Long, action: String, selected: Set<Long>,
                                  revision: Int, answer: String?, source: String): SessionInteraction = with(tx) {
        val row = requireNotNull(state.interactions[id]) { "交互不存在" }
        require(!row.isV3Question) { "请使用原问题的选项或直接发送消息。" }
        check(row.decisionStatus == DecisionStatus.Pending) { "该交互已处理" }
        require(row.revision == revision) { "提案已更新，请确认最新内容" }
        val proposals = row.batchId?.let { state.batch(it) }.orEmpty()
        val allowed = proposals.map { it.id }.toSet()
        require(action == InteractionAction.Confirm || selected.isEmpty())
        require(allowed.containsAll(selected)) { "所选项目已变化，请重新确认" }
        if (row.type == InteractionType.Proposal) {
            require(action == InteractionAction.Confirm || action == InteractionAction.Cancel)
            val draft = state.requireDraft(row, allowSuspended = action==InteractionAction.Cancel)
            val previous = state.activeTurn?.takeIf { it!=draft.turn }
            if (previous!=null) require(draft.turn.isV3 && source=="button" && previous.isV3 &&
                previous.status=="waiting_user" && previous.lastError!=null && previous.captureId==null &&
                state.proposals.values.none { it.turnId==previous.id } &&
                state.interactions.values.none { it.turnId==previous.id }) { "正在处理上一条消息，请稍后重试。" }
            if (action==InteractionAction.Confirm) require(proposals.none {
                it.id in selected && JSONObject(it.payload).has("pendingReminder")
            }) { "请先说明何时提醒，或告诉我不用提醒。" }
            if (action==InteractionAction.Confirm && draft.turn.detachedDraft) {
                require(selected.isNotEmpty()) { "请先选择需要确认的项目。" }
                BusinessRecords(db,clock).verifyDraft(proposals.filter { it.id in selected })
            }
            if (previous!=null) record(previous.copy(status="terminal",abortRequested=true,updateTime=clock.nowMillis()))
        }
        val answerText = if (action==InteractionAction.Confirm && JSONObject(row.definition).has("reviewQuery"))
            "确认补齐 ${selected.size} 笔"
        else requireNotNull(replyText(action, facts(row), selected.size, answer)) { "该操作不产生用户消息" }
        // 问卡的回答加一句「选择：」，让模型明确这是对上一个问题的回答，而不是新的一句话。
        val text = when {
            source == "composer" && action == InteractionAction.Cancel -> answer ?: answerText
            source == "composer" -> answerText
            action == InteractionAction.Respond && row.type == InteractionType.Choice -> "选择：" + answerText
            action == InteractionAction.Respond && row.type == InteractionType.Input -> "填写：" + answerText
            else -> answerText
        }
        val now = clock.nowMillis()
        val key = UUID.randomUUID().toString()
        // 确认/取消的结果由工具结果表达，不能再作为用户消息进入模型上下文；
        // 工具式提问（ask_user）同样用工具结果表达答案，也只有遗留的正文问卡才需要普通用户消息。
        val toolBacked = runCatching { JSONObject(row.definition).optString("toolCallId").isNotEmpty() }.getOrDefault(false)
        val kind = if (row.type == InteractionType.Proposal || toolBacked) "interaction_response" else "message"
        val message = insert(SessionMessage(
            conversationId = row.conversationId, turnId = row.turnId, seq = state.lastSeq + 1,
            role = "user", kind = kind, status = "complete", content = text,
            payload = JSONObject().put("action", action).put("revision", revision).put("source", source)
                .put("selected", JSONArray(selected.sorted())).toString(),
            replyToMessageId = row.messageId, interactionId = row.id, actionKey = key,
            createTime = now, updateTime = now,
        ))
        val decision = when (action) {
            InteractionAction.Confirm -> DecisionStatus.Confirmed
            InteractionAction.Cancel -> DecisionStatus.Cancelled
            else -> DecisionStatus.Answered
        }
        val execution = if (action == InteractionAction.Confirm) ExecutionStatus.Queued else ExecutionStatus.None
        val response = JSONObject().put("action", action).put("selected", JSONArray(selected.sorted()))
            .put("answer",answer?.trim())
            .put("revision", revision).put("text", text).put("source", source)
        val done = row.copy(decisionStatus = decision, executionStatus = execution, response = response.toString(),
            responseMessageId = message, responseKey = key, revision = revision, updatedTime = now, answeredTime = now)
        record(done)
        if (toolBacked && action == InteractionAction.Respond) {
            val turn = state.turns.getValue(requireNotNull(row.turnId))
            val call = JSONObject(row.definition).getString("toolCallId")
            val reply = JSONObject().put("role", "tool").put("tool_call_id", call)
                .put("content", JSONObject().put("status", "answered").put("answer", answer?.trim()).toString())
            TurnRepository(db, clock).checkpointIn(this, turn, "running", listOf(reply), rounds = 1)
        }
        val batch = row.batchId
        if (batch != null && row.type == InteractionType.Proposal) {
            if (action == InteractionAction.Confirm && selected.isNotEmpty()) freezeBatch(batch, selected, now)
            else publishConfirmation(batch, now, JSONObject())
        }
        done
    }

    internal fun supersedePending(tx: SessionTransaction, keep: String, by: Long?) {
        val now = clock.nowMillis()
        tx.state.interactions.values.filter {
            it.decisionStatus == DecisionStatus.Pending && it.blocking && it.batchId != null && it.batchId != keep
        }.forEach { tx.record(it.copy(decisionStatus = DecisionStatus.Superseded, supersededBy = by, updatedTime = now)) }
        tx.state.proposals.values.filter { it.status == "placed" && it.batchId != keep &&
            tx.state.turns[it.turnId]?.detachedDraft != true }
            .forEach { tx.record(it.copy(status = "superseded", updateTime = now)) }
    }

    suspend fun expire(cid: String, id: Long) = storage.change(cid, clock) {
        val row = state.interactions.getValue(id)
        if (row.decisionStatus == DecisionStatus.Pending)
            record(row.copy(decisionStatus = DecisionStatus.Expired, updatedTime = clock.nowMillis()))
    }

    suspend fun draft(cid: String, id: Long, draft: JSONObject) = storage.change(cid, clock) {
        val row = state.interactions.getValue(id)
        if (row.decisionStatus == DecisionStatus.Pending)
            record(row.copy(draft = draft.toString(), revision = row.revision + 1, updatedTime = clock.nowMillis()))
    }

    internal fun refreshSummary(tx: SessionTransaction, proposal: SessionProposal) =
        tx.refreshDraftSummary(listOf(proposal),clock.nowMillis())

    suspend fun repairWidgets(cid: String) = storage.change(cid, clock) {
        if (state.interactions.values.any { it.decisionStatus == DecisionStatus.Pending }) return@change
        val message = state.unregisteredWidgets()
            .chunked(40).flatMap { state.bodies.read(it) }
            .firstOrNull { LocalWidget.parseAny(it.content) != null } ?: return@change
        registerWidgets(this, message)
    }

    suspend fun backfillLegacy() {
        for (turn in storage.pending().filter { it.active }) storage.change(turn.conversationId, clock) {
            state.proposals.values.filter { it.status == "placed" && it.batchId != null }
                .groupBy { requireNotNull(it.batchId) }.forEach { (batch, rows) ->
                    if (state.interactions.values.any { it.batchId == batch }) return@forEach
                    val message = state.messages.values.lastOrNull { it.turnId == rows.first().turnId && it.role == "assistant" }
                        ?: return@forEach
                    createProposal(this, message.id, "p0", batch, rows)
                }
        }
    }
}
