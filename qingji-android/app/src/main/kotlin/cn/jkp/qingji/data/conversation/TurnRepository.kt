package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.CHAT_WINDOW
import cn.jkp.qingji.data.conversation.session.ChatWindow
import cn.jkp.qingji.data.conversation.session.ChatSlice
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

class TurnRepository(private val db: QingjiDatabase, internal val clock: TimeProvider = SystemTimeProvider) {
    private companion object { const val TITLE_LIMIT = 36 }
    internal val storage = db.sessions
    internal val interactions = InteractionRepository(db, clock)
    val warning get() = storage.warning
    suspend fun ready() = storage.ready()
    internal suspend fun runOnce(cid: String, id: Long, execute: suspend () -> SessionTurn) =
        storage.runOnce(cid,id,execute)
    internal suspend fun interrupt(cid: String, id: Long, byMessage: Boolean) =
        storage.change(cid,clock) { interruptIn(this,id,byMessage) }
    internal suspend fun <T> inspectSession(cid: String, read: (SessionState) -> T): T = storage.read(cid) { read(it) }
    internal fun historyUpdates(id: String) = storage.store.version(id)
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

    fun queue() = storage.afterReady { db.conversations().queue() }

    suspend fun defer(turn: SessionTurn, reason: String): SessionTurn {
        storage.change(turn.conversationId, clock) {
            check(state.turns[turn.id] == turn)
            record(IntentEvent(UUID.randomUUID().toString(), "defer", turn.id,
                JSONObject().put("status", "pending").put("reason", reason).toString(), clock.nowMillis()))
        }
        return turn(turn.conversationId, turn.id)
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
        val card = state.interactions[id]?.takeIf { it.pendingHistoricalQuestion() } ?: return@change
        recordAction(InteractionAction.Skip, clock.nowMillis(), card.turnId, card)
        closeQuestion(card, skipped=true)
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
            else endPaused(this,turn)
        }

    internal suspend fun SessionTransaction.closeQuestion(card: SessionInteraction, skipped: Boolean) {
        val call = JSONObject(card.definition).optString("toolCallId")
        val status = if (skipped) DecisionStatus.Skipped else "question_presented"
        record(if (skipped) card.copy(decisionStatus=status,updatedTime=clock.nowMillis()) else card.copy(blocking=false))
        if (!card.hasOpenQuestionCall()) return
        val turn = requireNotNull(state.activeTurn?.takeIf { it.id == card.turnId && it.status == "waiting_user" })
        val result = JSONObject().put("role", "tool").put("tool_call_id", call)
            .put("content", JSONObject().put("status", status).toString())
        checkpointIn(this, turn, "terminal", listOf(result))
    }

    suspend fun start(text: String, model: String, endpoint: String, params: String, conversation: String? = null): SessionTurn {
        require(text.isNotBlank())
        val now = clock.nowMillis()
        val options = JSONObject(params).currentRequest()
        val begin: suspend SessionTransaction.() -> SessionTurn = {
            acceptInput(this,text,model,endpoint,options.toString(),now,conversation==null)
        }
        return if (conversation == null) storage.create(now, begin) else storage.change(conversation, clock, begin)
    }

    /** 撤销后的复核是只读内部工作，不能伪造用户发言或进入原文补归纳队列。 */
    internal suspend fun recheckTitles(previous: SessionTurn, query: JSONObject): SessionTurn? =
        storage.change(previous.conversationId, clock) {
            if (state.maxTurn != previous.id || state.pendingTurn != null || previous.status != "terminal")
                return@change null
            val now = clock.nowMillis()
            val request = JSONObject().currentRequest().put("localReview", JSONObject().put("query", query))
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
            require(row.isOriginalInput(state) && state.turns.values.none { it.resumeMessageId == message })
            val id = insert(SessionTurn(conversationId = cid, status = "running", model = model,
                endpoint = endpoint, params = JSONObject(params).currentRequest().bindHistoricalInput(row,state.lastSeq).toString(), checkpointSeq = row.seq, createTime = now, updateTime = now,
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
        if (batch.isNotEmpty() && old.usesCurrentProtocol) checkpointQuestion(old,batch,next,now)
        record(Touch(now, now))
        for (item in batch) {
            val role = item.getString("role")
            if (old.usesCurrentProtocol) item.put("draftProtocol",CURRENT_PROTOCOL)
            val id = insert(SessionMessage(conversationId = old.conversationId, turnId = old.id, seq = state.lastSeq + 1,
                role = role, kind = if (item.has("tool_calls") || role == "tool") "tool_call" else "message",
                status = "complete", toolCallId = item.opt("tool_call_id") as? String,
                content = if (role == "tool") null else item.opt("content") as? String,
                replyToMessageId = replyTo?.messageId, interactionId = replyTo?.id,
                payload = item.toString(), createTime = now, updateTime = now))
            if (role == "assistant" && !old.usesCurrentProtocol) interactions.registerWidgets(this, state.messages.getValue(id))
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
