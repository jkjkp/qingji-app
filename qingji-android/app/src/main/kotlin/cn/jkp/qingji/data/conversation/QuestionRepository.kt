package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.Touch
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import cn.jkp.qingji.domain.interaction.InteractionType
import cn.jkp.qingji.domain.interaction.replyText
import cn.jkp.qingji.domain.time.TimeProvider
import java.util.UUID
import org.json.JSONObject

internal suspend fun TurnRepository.presentQuestion(
    turn: SessionTurn, call: ToolCallInput, assistant: JSONObject,
): SessionTurn = interactions.questions.present(this, turn, call, assistant)

internal suspend fun TurnRepository.resolveQuestion(
    turn: SessionTurn, interactionId: Long, revision: Int, status: String, sourceMessageId: Long? = null,
) = interactions.questions.resolve(turn, QuestionResponse(interactionId,revision,status,sourceMessageId))

/** 依据不能越过发问时的输入截点。点选仅能引用原问题已接收的真实选项，不能复用确认等动作。 */
internal fun SessionState.isQuestionBasis(
    messageId: Long, inputSeq: Long, deferred: Set<Long> = deferredInputTurns(),
): Boolean {
    val input = messages[messageId] ?: return false
    if (input.conversationId!=id || input.seq>inputSeq || input.role!="user" ||
        input.kind!="message" || input.status!="complete" || input.turnId in deferred) return false
    if (input.actionKey==null) return true
    val question = interactions[input.interactionId] ?: return false
    if (!question.isInlineQuestion || question.decisionStatus!=DecisionStatus.Answered ||
        question.messageId!=input.replyToMessageId || question.responseMessageId!=input.id ||
        question.responseKey!=input.actionKey) return false
    val response = question.response?.let(::JSONObject) ?: return false
    return response.optString("type")=="option_selected" && response.optString("source")=="button" &&
        response.optLong("interaction_id")==question.id && response.optInt("revision")==question.revision
}

/** 问题展示、实际作答与业务确认是独立事实。问卡没有业务执行入口。 */
internal class QuestionRepository(private val db: QingjiDatabase, private val clock: TimeProvider) {
    suspend fun present(
        repo: TurnRepository, turn: SessionTurn, call: ToolCallInput, assistant: JSONObject,
    ): SessionTurn {
        return db.sessions.change(turn.conversationId, clock) { publish(this,repo,turn,call,assistant) }
    }

    /** 同条输入有独立新增时，和已挂好的确认卡在一次事务中发布。每个工具分别闭合。 */
    suspend fun publish(tx: SessionTransaction, repo: TurnRepository, turn: SessionTurn,
        call: ToolCallInput, assistant: JSONObject): SessionTurn {
        require(turn.usesCurrentProtocol && call.name == "ask_user" && call.id.isNotBlank())
        val calls = assistant.optJSONArray("tool_calls")
        val wire = calls?.optJSONObject(0)
        require(assistant.optString("role") == "assistant" && calls?.length() == 1 &&
            wire?.optString("id") == call.id && wire.optJSONObject("function")?.optString("name") == call.name) {
            "提问需要一个独立的工具调用。"
        }
        val question = QuestionDefinition.read(call.arguments)
        val owner = JSONObject(assistant.toString()).put("draftProtocol", CURRENT_PROTOCOL)
        return with(tx) {
            require(state.turns[turn.id]==turn && (turn.detachedDraft || state.activeTurn == turn && turn.status == "running")) { "本轮对话已结束。" }
            if (question.basisMessageIds.isNotEmpty()) {
                val upper = JSONObject(requireNotNull(turn.params)).exactLong("inputSeq")
                val deferred = state.deferredInputTurns()
                require(question.basisMessageIds.all { state.isQuestionBasis(it,upper,deferred) }) {
                    "问题依据只能是本次输入之前或本次已收到的本会话用户原话。"
                }
            }
            question.options.forEach(::checkCategory)
            checkTargets(turn,question.options)
            val id = state.maxInteraction + 1
            val messageId = state.maxMessage + 1
            val now = clock.nowMillis()
            val result = JSONObject().put("status", "question_presented").put("saved", false)
                .put("interaction_id", id).put("revision", 1)
            val receipt = JSONObject().put("role", "tool").put("tool_call_id", call.id)
                .put("content", result.toString())
            val done = repo.checkpointIn(this,turn,if (turn.detachedDraft) "waiting_user" else "terminal",
                listOf(owner,receipt),updateQueue=!turn.detachedDraft)
            val card = SessionInteraction(
                conversationId = state.id, turnId = turn.id, messageId = messageId,
                blockId = "question", type = InteractionType.Choice, blocking = false,
                decisionStatus = DecisionStatus.Pending, executionStatus = ExecutionStatus.None,
                definition = question.json(call.id).toString(), createdTime = now, updatedTime = now,
            )
            check(insert(card) == id)
            done
        }
    }

    private fun checkCategory(option: QuestionOption) {
        val id = option.categoryId ?: return
        val category = db.ledgerCategories().find(id)
        require(category != null && !category.isDeleted && category.name == option.label) {
            "类别不存在或已更名，请重新查询并提供当前类别。"
        }
    }

    private fun SessionTransaction.pending(expected: SessionInteraction): SessionInteraction {
        val row = state.interactions[expected.id]
        require(row != null && row == expected && row.isInlineQuestion &&
            row.decisionStatus == DecisionStatus.Pending && !row.blocking &&
            state.turns[row.turnId]?.usesCurrentProtocol == true && JSONObject(row.definition).opt("draftProtocol") == CURRENT_PROTOCOL) {
            "问题已更新或已处理。"
        }
        return row
    }

    private fun SessionTransaction.checkTargets(turn: SessionTurn,options: List<QuestionOption>) {
        val pending = mutableMapOf<Long,Pair<PendingDraft,ProposalScope>>()
        for (option in options) {
            val id = option.targets.firstOrNull()?.interactionId ?: continue
            require(option.targets.all { it.interactionId==id }) {
                "每个选项仅可指定同一张卡内的项目，跨卡请分别列出选项。"
            }
            val (draft,scope) = pending.getOrPut(id) {
                val card = state.interactions[id]
                require(card != null && card.type == InteractionType.Proposal && card.conversationId == state.id) {
                    "原操作不存在，请重新核对。"
                }
                state.requireDraft(card) to state.questionTargetScope(turn,card)
            }
            scope.checkTargetOption(option.targets)
            for (ref in option.targets) require(draft.card.revision == ref.revision && draft.rows.any { row ->
                row.id == ref.proposalId && row.conversationId == state.id && row.batchId == draft.card.batchId
            }) { "候选内容已更新，请重新核对。" }
        }
    }

    /** 选项依据原卡、版本和选项 ID 重新读取。回答和新运行一起提交，重启时不会再恢复旧调用。 */
    suspend fun answer(
        card: SessionInteraction, optionId: String, model: String, endpoint: String, params: String,
    ): SessionTurn = db.sessions.change(card.conversationId, clock) {
        val row = pending(card)
        val previous = state.activeTurn
        if (previous!=null) require(previous.usesCurrentProtocol && previous.status=="waiting_user" && previous.lastError!=null &&
            previous.captureId==null && state.proposals.values.none { it.turnId==previous.id } &&
            state.interactions.values.none { it.turnId==previous.id }) { "正在处理上一条消息，请稍后重试。" }
        val definition = QuestionDefinition.read(row.definition)
        val option = definition.options.singleOrNull { it.id == optionId }
        require(option != null && option.action == "select") { "请选择有效选项，或直接发送消息。" }
        val owner = requireNotNull(state.turns[row.turnId])
        // 展示时核对所有选项。点选只涉及选中项所属的整卡版本，其他独立卡的修订不使它失效。
        checkTargets(owner,listOf(option))
        checkCategory(option)
        val now = clock.nowMillis()
        if (previous!=null) record(previous.copy(status="terminal",abortRequested=true,updateTime=now))
        val config = JSONObject(params).put("inputSeq", state.lastSeq + 1).put("autoEligible", false)
        require(config.checkedProtocol() == CURRENT_PROTOCOL)
        state.keepQuestionCandidates(owner,option,config)
        val id = insert(SessionTurn(conversationId = state.id, status = "running", model = model,
            endpoint = endpoint, params = config.toString(), checkpointSeq = state.lastSeq + 1,
            createTime = now, updateTime = now))
        val data = row.event("option_selected").put("option_id", option.id).put("value", option.value)
            .put("category_id", option.categoryId).put("targets", option.targetList()).put("action", InteractionAction.Respond)
        button(row, now, id, option.label, data, DecisionStatus.Answered)
        state.turns.getValue(id)
    }

    suspend fun skip(card: SessionInteraction) {
        db.sessions.change(card.conversationId, clock) {
            val row = pending(card)
            val text = requireNotNull(replyText(InteractionAction.Skip, emptyList(), 0))
            val data = row.event("question_skipped").put("action", InteractionAction.Skip)
            button(row, clock.nowMillis(), row.turnId, text, data, DecisionStatus.Skipped)
        }
    }

    private fun SessionInteraction.event(type: String): JSONObject = JSONObject().put("type", type)
        .put("interaction_id", id).put("revision", revision)

    private fun SessionTransaction.button(
        row: SessionInteraction, now: Long, turn: Long?, text: String, data: JSONObject, status: String,
    ) {
        val key = UUID.randomUUID().toString()
        val answer = data.put("source", "button").put("text", text).toString()
        val id = insert(SessionMessage(conversationId = state.id, turnId = turn, seq = state.lastSeq + 1,
            role = "user", kind = if (status == DecisionStatus.Answered) "message" else "action_response",
            status = "complete", content = text, replyToMessageId = row.messageId,
            interactionId = row.id, actionKey = key,
            payload = data.put("role", "user").put("content", text).toString(), createTime = now, updateTime = now))
        record(row.copy(decisionStatus = status, response = answer, responseMessageId = id,
            responseKey = key, answeredTime = now, updatedTime = now))
        record(Touch(now, now))
    }

    suspend fun resolve(turn: SessionTurn, link: QuestionResponse) {
        db.sessions.change(turn.conversationId,clock) { respondToQuestion(turn,link,clock.nowMillis()) }
    }
}
