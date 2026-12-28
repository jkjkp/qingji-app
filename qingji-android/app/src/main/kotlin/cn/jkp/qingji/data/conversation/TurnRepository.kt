package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.CHAT_WINDOW
import cn.jkp.qingji.data.conversation.session.ChatWindow
import cn.jkp.qingji.data.conversation.session.ChatSlice
import cn.jkp.qingji.data.conversation.session.Compact
import cn.jkp.qingji.data.conversation.session.IntentEvent
import cn.jkp.qingji.data.conversation.session.Rename
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.domain.interaction.InteractionAction
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.Touch
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.util.UUID

internal fun SessionState.contextMessages(captureTurn: Long?) = bodies.read(messages.values.filter {
    // 补归纳只读自己的原文与工具回执，即使后续对话已触发摘要压缩。
    val included = if (captureTurn != null) it.turnId == captureTurn
        else !it.isCompacted && turns[it.turnId]?.deferredCaptureId == null
    included && it.kind != "action_response" && it.kind != "interaction_response" && it.kind != "execution_result"
})

class TurnRepository(private val db: QingjiDatabase, internal val clock: TimeProvider = SystemTimeProvider) {
    internal val storage = db.sessions
    internal val interactions = InteractionRepository(db, clock)
    private companion object { const val TITLE_LIMIT = 36 }
    val warning get() = storage.warning
    suspend fun ready() = storage.ready()
    internal suspend fun runOnce(cid: String, id: Long, execute: suspend () -> SessionTurn) =
        storage.runOnce(cid,id,execute)
    internal suspend fun holdCapture(turn: SessionTurn) = storage.holdCapture(turn,clock)
    internal suspend fun interrupt(cid: String, id: Long, byMessage: Boolean) =
        storage.change(cid,clock) { interruptIn(this,id,byMessage) }
    internal suspend fun <T> inspectSession(cid: String, read: (SessionState) -> T): T = storage.read(cid) { read(it) }
    internal fun historyUpdates(id: String) = storage.store.version(id)
    internal suspend fun replyContext(cid: String) = storage.read(cid) { it.replyContext() }

    /** 游标是从会话起点计数的绝对位置。读取异常交给请求方，不能被普通观察流的警告吞掉。 */
    internal suspend fun historyPage(id: String, end: Int?, size: Int, anchor: Long? = null,
        reader: ChatWindow = ChatWindow()): ChatSlice {
        require(size in 1..CHAT_WINDOW)
        return storage.read(id) { state ->
            val total = state.historySize
            val index = anchor?.let { state.historyIndex(it) } ?: -1
            val boundary = if (index >= 0) minOf(total,index + size - size/4) else (end ?: total).coerceIn(0,total)
            reader.read(state,size,total-boundary).copy(epoch=state.historyEpoch)
        }
    }

    fun summaryCount(id: String) = storage.observe(id, 0) { it.summaryCount }
    suspend fun context(id: String, captureTurn: Long? = null) = storage.read(id) { it.contextMessages(captureTurn) }
    internal suspend fun contextSnapshot(turn: SessionTurn) = storage.read(turn.conversationId) { it.semanticRows(turn) to it.lastSeq }
    suspend fun summarize(id: String, through: Long, expectedLast: Long, content: String) = storage.change(id, clock) {
        check(state.lastSeq == expectedLast)
        record(Compact(through))
        val now = clock.nowMillis()
        val summary = JSONObject().put("role", "assistant").put("content", content)
        insert(SessionMessage(conversationId = id, seq = expectedLast + 1, role = "assistant", kind = "summary",
            status = "complete", content = content, payload = summary.toString(), createTime = now, updateTime = now))
    }

    fun queue() = storage.afterReady { db.conversations().queue() }

    suspend fun defer(turn: SessionTurn, reason: String): SessionTurn {
        storage.change(turn.conversationId, clock) {
            check(state.turns[turn.id] == turn)
            record(IntentEvent(UUID.randomUUID().toString(), "defer", turn.id,
                JSONObject().put("status", "pending").put("reason", reason).toString(), clock.nowMillis()))
        }
        return turn(turn.conversationId, turn.id)
    }

    suspend fun switchToCapture(turn: SessionTurn, params: JSONObject) = storage.change(turn.conversationId, clock) {
        check(state.turns[turn.id] == turn)
        turn.copy(params = params.toString()).also(::record)
    }

    suspend fun retry(turn: SessionTurn, model: String, endpoint: String, params: JSONObject) =
        storage.change(turn.conversationId, clock) {
            require(state.turns[turn.id] == turn && turn.captureId != null && turn.roundCount == 0 &&
                (turn.deferredCaptureId != null || turn.status == "running") &&
                (state.activeTurn == null || state.activeTurn == turn)) { "归纳请求已变化，请重新检查。" }
            require(model == turn.model && endpoint == turn.endpoint &&
                params.opt("provider") == JSONObject(turn.params!!).opt("provider")) { "请切回原模型服务再试。" }
            turn.copy(status = "running", lastError = null).also(::record)
        }

    suspend fun select(requested: String?, stored: String?) = storage.select(requested, stored)
    fun title(id: String) = storage.title(id)
    fun pendingCount() = storage.afterReady { db.conversations().pendingCount() }
    suspend fun firstPendingConversation(): String? {
        ready()
        return pendingConversation(db.conversations().pendingIds().toSet())
    }

    fun sessions() = storage.rows()
    fun sessionRows() = sessions().map { rows -> rows.map { ConversationRow(it, it.preview) } }
    suspend fun renameSession(id: String, title: String) = storage.change(id, clock) {
        val clean = title.trim()
        require(clean.isNotEmpty() && clean.length <= TITLE_LIMIT) { "名称需要 1 到 $TITLE_LIMIT 个字" }
        record(Rename(clean, clock.nowMillis()))
    }
    suspend fun deleteSession(id: String) = storage.delete(id)
    suspend fun bytes() = storage.bytes()
    fun recent(id: String, limit: Int) = storage.observe(id, emptyList()) { s ->
        s.recent(limit)
    }
    suspend fun after(cid: String, seq: Long) = storage.read(cid) { s -> s.bodies.read(s.messages.values.filter { it.seq > seq }) }
    suspend fun lastSeq(cid: String) = storage.read(cid) { it.lastSeq }
    fun latest(id: String) = storage.observe<SessionTurn?>(id, null) { it.pendingTurn ?: it.turns[it.maxTurn] }
    suspend fun clear() = storage.clear()
    fun messages(id: String) = storage.observe(id, emptyList()) { it.bodies.read(it.messages.values.toList()) }
    suspend fun turn(cid: String, id: Long) = storage.read(cid) { it.turns.getValue(id) }
    suspend fun pending() = storage.pending()

    suspend fun pendingConversation(captureIds: Set<Long>): String? =
        pending().firstOrNull { it.captureId in captureIds }?.conversationId

    suspend fun skipQuestion(cid: String, id: Long) = storage.change(cid, clock) {
        val card = state.question()?.takeIf { it.id == id } ?: return@change
        recordAction(InteractionAction.Skip, clock.nowMillis(), card.turnId, card)
        closeQuestion(card, DecisionStatus.Skipped)
    }

    suspend fun decidePause(expected: SessionTurn, resume: Boolean): SessionTurn? =
        storage.change(expected.conversationId, clock) {
            val turn = state.pendingTurn?.takeIf { it == expected } ?: return@change null
            if (state.interactions.values.any { it.turnId == turn.id && it.decisionStatus == DecisionStatus.Pending } ||
                state.proposals.values.any { it.turnId == turn.id && it.status == "placed" }) return@change null
            if (!resume && (turn.status != "waiting_user" || turn.captureId != null || turn.lastError == null))
                return@change null
            val now = clock.nowMillis()
            turn.lastError?.let { localNote(turn.id, now, pauseReason(it)) }
            recordAction(if (resume) InteractionAction.Resume else InteractionAction.EndTurn, now, turn.id)
            if (resume) turn.copy(checkpointSeq = state.lastSeq, updateTime = now).also(::record)
            else checkpointIn(this, turn, "terminal", listOf(JSONObject().put("role", "assistant")
                .put("content", "本次处理已结束，已保存的记录保留。")), abort = true)
        }

    internal suspend fun SessionTransaction.closeQuestion(card: SessionInteraction, status: String) {
        val call = JSONObject(card.definition).optString("toolCallId")
        record(card.copy(decisionStatus = status, updatedTime = clock.nowMillis()))
        if (call.isEmpty()) return
        val turn = requireNotNull(state.activeTurn?.takeIf { it.id == card.turnId && it.status == "waiting_user" })
        val result = JSONObject().put("role", "tool").put("tool_call_id", call)
            .put("content", JSONObject().put("status", status).toString())
        checkpointIn(this, turn, "terminal", listOf(result))
    }

    private suspend fun SessionTransaction.reply(card: SessionInteraction, text: String): SessionTurn? {
        val definition = JSONObject(card.definition)
        val call = definition.optString("toolCallId")
        val cancel = text.trimEnd('。','！','!') in setOf("跳过","取消","算了","不记了","算了，不记了","不用了","取消记账","先不记了")
        val turn = state.activeTurn
        if (call.isNotEmpty() && !cancel) {
            require(turn != null && turn.id == card.turnId && turn.status == "waiting_user") { "问题已更新，请重试" }
            val options = definition.getJSONArray("options")
            if (text.matches(Regex("""[¥￥]?\d+(\.\d{1,2})?\s*(元|块)?""")) ||
                (0 until options.length()).any { options.getJSONObject(it).optString("label") == text }) {
                interactions.decideIn(this, card.id, InteractionAction.Respond, emptySet(), card.revision, text, "composer")
                return state.turns.getValue(turn.id)
            }
        }
        closeQuestion(card, if (cancel) DecisionStatus.Skipped else DecisionStatus.Superseded)
        if (!cancel) return null
        val now = clock.nowMillis()
        insert(SessionMessage(conversationId = state.id, turnId = card.turnId, seq = state.lastSeq + 1, role = "user",
            kind = "interaction_response", status = "complete", content = text, replyToMessageId = card.messageId,
            interactionId = card.id, createTime = now, updateTime = now))
        return state.turns.getValue(requireNotNull(card.turnId))
    }

    suspend fun start(text: String, model: String, endpoint: String, params: String, conversation: String? = null): SessionTurn {
        require(text.isNotBlank())
        val now = clock.nowMillis()
        val begin: suspend SessionTransaction.() -> SessionTurn = begin@{
            val protocol = JSONObject(params).checkedProtocol()
            if (protocol == 3) return@begin acceptInput(this, text, model, endpoint, params, now, conversation == null)
            if (conversation == null) {
                val greeting = Regex("(?i)(?:你好[呀啊]?|您好|嗨|在吗|早上好|hi|hello)[！!？?。 ]*").matches(text.trim())
                record(Rename(text.take(TITLE_LIMIT),now,provisional=greeting))
            } else if (state.provisionalTitle) {
                val topic = when {
                    text.contains("标题") && Regex("账|帐|备注|消费|支出").containsMatchIn(text) -> "整理账目标题"
                    Regex("消费|账单|收支|开销|记账|支出").containsMatchIn(text) -> "账目与收支"
                    Regex("待办|提醒|日程").containsMatchIn(text) -> "待办与日程"
                    text.contains("想法") -> "记录想法"
                    JSONObject(params).optString("intent")=="CREATE" ->
                        text.substringBefore('，').substringBefore(',').trim().take(TITLE_LIMIT).ifBlank { null }
                    else -> null
                }
                if (topic!=null) record(Rename(topic,now))
            }
            val question = state.question()
            if (question != null) reply(question, text)?.let { return@begin it }
            val active = state.activeTurn
            if (active?.status == "waiting_user" && active.lastError != null &&
                state.proposals.values.none { it.turnId == active.id && it.status == "placed" }) {
                checkpointIn(this, active, "terminal", emptyList(), abort = true)
            }
            require(state.activeTurn == null) { "正在处理上一条消息，请稍后重试" }
            val id = insert(SessionTurn(conversationId = state.id, status = "pending", model = model,
                endpoint = endpoint, params = params, createTime = now, updateTime = now))
            checkpointIn(this, state.turns.getValue(id), "running",
                listOf(JSONObject().put("role","user").put("content",text)), replyTo = question ?: state.referencedInteraction(params))
        }
        return if (conversation == null) storage.create(now, begin) else storage.change(conversation, clock, begin)
    }

    /** 撤销后的复核是只读内部工作，不能伪造用户发言或进入原文补归纳队列。 */
    internal suspend fun recheckTitles(previous: SessionTurn, query: JSONObject): SessionTurn? =
        storage.change(previous.conversationId, clock) {
            if (state.maxTurn != previous.id || state.pendingTurn != null || previous.status != "terminal")
                return@change null
            val now = clock.nowMillis()
            val request = JSONObject().put("localReview", JSONObject().put("query", query))
            val id = insert(SessionTurn(conversationId = state.id, status = "running", model = previous.model,
                endpoint = previous.endpoint, params = request.toString(), checkpointSeq = state.lastSeq,
                createTime = now, updateTime = now))
            state.turns.getValue(id)
        }

    suspend fun resumeAt(cid: String, message: Long, model: String, endpoint: String, params: String) =
        storage.change(cid, clock) {
            require(state.activeTurn == null) { "正在处理上一条消息，请稍后重试" }
            val now = clock.nowMillis()
            val row = checkNotNull(state.messages[message]) { "用户消息不存在" }
            require(row.role == "user" && state.turns.values.none { it.resumeMessageId == message })
            val id = insert(SessionTurn(conversationId = cid, status = "running", model = model,
                endpoint = endpoint, params = params, checkpointSeq = row.seq, createTime = now, updateTime = now,
                resumeMessageId = message))
            record(Touch(now, now))
            state.turns.getValue(id)
        }

    suspend fun checkpoint(old: SessionTurn, state: String, batch: List<JSONObject> = emptyList(),
                           error: String? = null, signature: String? = old.noProgressSignature,
                           abort: Boolean = false, rounds: Int? = null, snapshot: JSONObject? = null) =
        storage.change(old.conversationId, clock) {
            checkpointIn(this, old, state, batch, error, signature, abort, rounds, snapshot)
        }

    internal suspend fun checkpointIn(tx: SessionTransaction, old: SessionTurn, next: String,
        batch: List<JSONObject>, error: String? = null, signature: String? = old.noProgressSignature,
        abort: Boolean = false, rounds: Int? = null, snapshot: JSONObject? = null,
        updateQueue: Boolean = true, replyTo: SessionInteraction? = null): SessionTurn = with(tx) {
        check(state.turns[old.id] == old && old.status != "terminal")
        val now = clock.nowMillis()
        if (batch.isNotEmpty() && old.isV3) checkpointQuestion(old,batch,next,now)
        record(Touch(now, now))
        for (item in batch) {
            val role = item.getString("role")
            if (old.isV3) item.put("draftProtocol",3)
            val id = insert(SessionMessage(conversationId = old.conversationId, turnId = old.id, seq = state.lastSeq + 1,
                role = role, kind = if (item.has("tool_calls") || role == "tool") "tool_call" else "message",
                status = "complete", toolCallId = item.opt("tool_call_id") as? String,
                content = if (role == "tool") null else item.opt("content") as? String,
                replyToMessageId = replyTo?.messageId, interactionId = replyTo?.id,
                payload = item.toString(), createTime = now, updateTime = now))
            if (role == "assistant" && !old.isV3) interactions.registerWidgets(this, state.messages.getValue(id))
        }
        snapshot?.let { payload ->
            insert(SessionMessage(conversationId = old.conversationId, turnId = old.id, seq = state.lastSeq + 1,
                role = "assistant", kind = "display", status = "complete", payload = payload.toString(),
                createTime = now, updateTime = now))
        }
        if (updateQueue && old.captureId != null) {
            val status = when {
                next=="running" && state.readingCapture(old) -> null
                next=="waiting_user" && error!=null && state.readingCapture(old) -> "pending"
                else -> captureStatusAfterCheckpoint(next,batch.isNotEmpty(),error,abort)
            }
            if (status!=null) {
                record(IntentEvent(UUID.randomUUID().toString(), "queue", old.id, JSONObject()
                    .put("status", status).put("reason", error).toString(), now))
            }
        }
        val round = rounds ?: if (batch.firstOrNull()?.optString("role") == "assistant") 1 else 0
        old.copy(status = next, roundCount = old.roundCount + round, checkpointSeq = state.lastSeq,
            noProgressSignature = signature, lastError = error, updateTime = now, abortRequested = abort).also(::record)
    }
}

/** 等待用户确认也算已解析。仅因错误暂停且没有新消息时保留队列，等待重试。 */
internal fun captureStatusAfterCheckpoint(next: String, hasMessages: Boolean, error: String?, abort: Boolean): String? {
    val parsed = hasMessages || next == "terminal" || (next == "waiting_user" && error == null)
    if (!parsed) return null
    return if (abort) "failed" else "parsed"
}
