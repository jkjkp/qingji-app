package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.containsInternalReceipt
import cn.jkp.qingji.domain.interaction.historicalAssistantText

import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.agent.structured.ledgerPeriod
import cn.jkp.qingji.data.conversation.QuestionDefinition
import cn.jkp.qingji.data.conversation.deferredInputTurns
import cn.jkp.qingji.data.conversation.isQuestionBasis
import cn.jkp.qingji.data.conversation.isConversationInput
import cn.jkp.qingji.data.conversation.isInlineQuestion
import cn.jkp.qingji.data.conversation.mergedSuccessor
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.turnInputs
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionType
import java.time.Instant
import java.time.ZoneId
import org.json.JSONObject

/** 只在会话读锁内临时使用。压缩标记不删除原文，旧工具批次永远不进入当前协议。 */
internal class ConversationMemory(private val state: SessionState, val turn: SessionTurn) {
    init {
        require(state.id == turn.conversationId && state.turns.containsKey(turn.id))
    }

    val params = JSONObject(turn.params ?: "{}")
    // 回合对象可能早于一次切换、恢复或中断。旧实例没有资格继续投影原服务的工具对。
    fun sameProtocol(): Boolean {
        val owner = state.turns[turn.id] ?: return false
        if (owner.abortRequested || owner.model != turn.model || owner.endpoint != turn.endpoint) return false
        val bound = JSONObject(owner.params ?: "{}")
        return listOf("provider","draftProtocol","support","inputSeq","protocolAfter","max").all { bound.opt(it) == params.opt(it) }
    }
    val inputs = state.bodies.read(state.turnInputs(turn,params))
    private val first = inputs.firstOrNull()?.seq ?: 0L
    private val last = inputs.lastOrNull()
    val resumed = turn.captureId != null || state.messages.values.any {
        it.seq > (last?.seq ?: 0L) && it.turnId != turn.id && it.isConversationInput()
    }
    private val reference = params.optJSONObject("draftTarget") ?: inputs.asReversed().firstNotNullOfOrNull {
        state.turns[it.turnId]?.params?.let { raw -> JSONObject(raw).optJSONObject("draftTarget") }
    }
    val referenceBatch = reference?.optString("batch")
    val activeReference = reference?.only("id", "messageId", "revision", "item", "field")
    val referenced = (reference?.optLong("id") ?: last?.interactionId)
    private val deferred = state.deferredInputTurns()
    private val byTurn = buildMap {
        for (row in state.messages.values) {
            if (row.seq >= first) break
            if (row.isConversationInput() && row.turnId != null && past(row)) putIfAbsent(row.turnId,row)
        }
    }

    // 已结束的连发也是同一轮的依据。索引只用恢复截点之前可见的输入，按原始时间保留每条 ID。
    private val mergedHistory by lazy {
        val ends = mutableMapOf<Long, Long>()
        for (old in state.turns.values.toList().asReversed()) {
            if (old.id !in byTurn) continue
            val next = old.mergedSuccessor()?.takeIf { it in byTurn } ?: continue
            val end = ends.getOrPut(next) { next }
            ends[old.id] = end
        }
        val groups = mutableMapOf<Long,MutableSet<Long>>()
        for ((key,row) in byTurn) {
            val end = ends[key] ?: continue
            groups.getOrPut(end) { linkedSetOf() }.add(row.id)
        }
        buildMap<Long,Set<Long>> {
            for (group in groups.values) for (id in group) put(id,group)
        }
    }

    fun inputGroup(id: Long): Set<Long> = mergedHistory[id] ?: setOf(id)

    fun past(row: SessionMessage): Boolean = row.seq < first && row.kind != "summary" && row.turnId !in deferred
    fun previous(id: Long) = state.messages[id]?.takeIf(::past)
    fun bodies(rows: List<SessionMessage>) = state.bodies.read(rows)
    fun currentProtocol() = bodies(state.messages.values.filter {
        it.turnId == turn.id && it.seq > maxOf(last?.seq ?: 0L,params.optLong("protocolAfter")) &&
            it.kind in setOf("message", "tool_call") && it.role in setOf("assistant", "tool")
    })

    // 本轮点选和原问题的状态更新同时发生。离线恢复时仍需知道本次选项属于哪一道题。
    private fun ownsSelection(card: SessionInteraction): Boolean {
        if (!question(card) || card.decisionStatus!=DecisionStatus.Answered || card.responseKey==null) return false
        val input = inputs.singleOrNull { it.id==card.responseMessageId } ?: return false
        if (input.interactionId!=card.id || input.actionKey!=card.responseKey || input.replyToMessageId!=card.messageId)
            return false
        val event = input.payload?.let(::JSONObject) ?: return false
        return event.optString("type")=="option_selected" && event.optString("source")=="button" &&
            event.optLong("interaction_id")==card.id && event.optInt("revision")==card.revision
    }

    // 旧请求恢复只看当时已有的信息。若某张卡后来被编辑或决定，不能把新状态倒灌给早期请求。
    private fun visible(card: SessionInteraction): Boolean {
        if (previous(card.messageId) == null) return false
        // 点选结果还在等待归纳时，原问题的 response 也不能把这条尚未完成的回答带入其他回合。
        val answer = card.responseMessageId
        if (state.messages[answer]?.turnId in deferred && !ownsSelection(card)) return false
        return !resumed || card.updatedTime <= (last?.createTime ?: 0L) &&
            (answer == null || previous(answer) != null || ownsSelection(card))
    }
    val cards = state.interactions.values.filter(::visible).sortedWith(
        compareByDescending<SessionInteraction> { it.id == referenced }
            .thenByDescending { it.updatedTime }.thenByDescending { it.decisionStatus == DecisionStatus.Pending }.thenByDescending { it.id }
    )
    private val byMessage = cards.groupBy { it.messageId }
    private val proposals = state.proposals.values.groupBy { it.batchId }
    fun rows(card: SessionInteraction): List<SessionProposal> =
        if (card.batchId == null) emptyList() else proposals[card.batchId].orEmpty().filter {
            it.turnId == card.turnId && (!resumed || it.updateTime <= (last?.createTime ?: 0L))
        }
    fun question(card: SessionInteraction) = card.type in setOf(InteractionType.Choice, InteractionType.Input)

    /** 跨话题的补问可引用旧条件，但不继承原问卡、旧提案或执行权限。恢复时同时检查两个截点。 */
    fun questionBasis(card: SessionInteraction): List<Long> {
        if (!question(card) || !card.definition.contains("\"basisMessageIds\"") || !card.isInlineQuestion) return emptyList()
        val owner = previous(card.messageId) ?: return emptyList()
        val raw = state.turns[card.turnId]?.params ?: return emptyList()
        val upper = minOf(owner.seq-1,JSONObject(raw).optLong("inputSeq"))
        val ids = try {
            QuestionDefinition.basisMessageIds(JSONObject(card.definition))
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }
        return ids.filter { previous(it)!=null && state.isQuestionBasis(it,upper,deferred) }
    }

    fun subject(card: SessionInteraction, payload: JSONObject? = null): Long? {
        val source = payload?.optLong("sourceMessageId")?.let(::previous)?.takeIf { it.isConversationInput() }
        return source?.id ?: card.turnId?.let { byTurn[it]?.id }
    }

    fun stamp(row: SessionMessage): JSONObject {
        val zoneName = state.turns[row.turnId]?.params?.let { JSONObject(it).optString("zone") }
        val zone = zoneName?.takeIf(String::isNotBlank)?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        val at = Instant.ofEpochMilli(row.createTime)
        return JSONObject().put("messageId", row.id).put("seq", row.seq).put("turnId", row.turnId)
            .put("role", row.role).put("kind", row.kind).put("zone", zone?.id ?: "unknown")
            .put("sentAt", zone?.let { at.atZone(it).toOffsetDateTime().toString() } ?: at.toString())
            .put("replyToMessageId", row.replyToMessageId).put("interactionId", row.interactionId)
    }

    fun inputInfo(row: SessionMessage): JSONObject {
        val stamp = stamp(row)
        state.turns[row.turnId]?.params?.let { raw ->
            val config = JSONObject(raw)
            stamp.put("inputSeq",config.opt("inputSeq")).put("inputSource",config.opt("inputSource"))
            if (row.turnId != turn.id) stamp.put("merged",true)
                .put("reference",config.optJSONObject("draftTarget")?.only("id","revision","messageId","field","item"))
        }
        val event = row.payload?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (event?.optString("type") in setOf("option_selected", "question_skipped")) {
            stamp.put("event", event?.only("type","interaction_id","revision","option_id","value","text","source","category_id","targets"))
        }
        return stamp
    }

    fun historical(row: SessionMessage): JSONObject? {
        val record = stamp(row)
        // 追问可沿用时间范围。旧工具结果、金额和调用标识不进入新一轮。
        if (row.role == "tool" && row.kind == "tool_call") {
            val raw = row.payload ?: return null
            val result = runCatching { JSONObject(JSONObject(raw).getString("content")) }.getOrNull()
            return result?.ledgerPeriod()?.let { record.put("ledgerPeriod", it) }
        }
        val ids = byMessage[row.id]
        if (!ids.isNullOrEmpty()) record.put("interactionIds", org.json.JSONArray(ids.map { it.id }))
        val content = when (row.kind) {
            StructuredSnapshots.KIND -> StructuredSnapshots.plainText(row.payload)
            "message", "execution_result", "undo_note" -> row.content
            "tool_call" -> if (!ids.isNullOrEmpty() && row.role == "assistant") {
                val snapshot = row.payload?.let { JSONObject(it).optJSONObject("questionDisplay") }
                val text = snapshot?.let { StructuredSnapshots.plainText(it.toString()) }
                listOfNotNull(row.content,text).joinToString("\n")
            } else null
            "interaction_response" -> if (row.actionKey == null) row.content else null
            "draft_receipt" -> null
            else -> null
        }
        if (content.isNullOrBlank() && ids.isNullOrEmpty()) return null
        val visible = when {
            row.role != "assistant" -> content
            content?.containsInternalReceipt() == true -> null
            row.kind == "message" -> content?.historicalAssistantText()
            else -> content
        }
        return record.put("text", visible)
    }

    /** 只按索引读取当前页，避免加载整个长会话（包括延迟读取的大正文）。 */
    fun preceding(beforeSeq: Long): Sequence<SessionMessage> = sequence {
        var high = state.historySize
        val end = minOf(first, beforeSeq)
        // historyRange 本身会读正文。用元数据寻找截点，避免恢复旧请求时读取后续大消息。
        val next = state.messages.values.firstOrNull { it.seq >= end && it.kind != "summary" }
        if (next != null) high = state.historyIndex(next.id)
        while (high > 0) {
            val low = (high - 12).coerceAtLeast(0)
            state.historyRange(low, high).filter(::past).forEach { yield(it) }
            high = low
        }
    }

    fun cardFor(row: SessionMessage): List<SessionInteraction> = byMessage[row.id].orEmpty()

    fun relatedTo(id: Long): Set<Long> {
        val row = previous(id) ?: return emptySet()
        val group = inputGroup(id)
        val linked = cards.filter { c ->
            c.messageId == id || c.id == row.interactionId || c.turnId == row.turnId && row.turnId != null ||
                subject(c) in group || c.responseMessageId in group || questionBasis(c).any { it in group } ||
                rows(c).any { p ->
                    val data = JSONObject(p.payload)
                    subject(c,data) in group || data.originIds().any { it in group }
                }
        }
        return buildSet {
            addAll(group)
            row.replyToMessageId?.let(::add)
            for (card in linked) {
                add(card.messageId)
                card.responseMessageId?.let(::add)
                subject(card)?.let(::add)
                addAll(questionBasis(card))
                for (item in rows(card)) {
                    val data = JSONObject(item.payload)
                    subject(card,data)?.let(::add)
                    addAll(data.originIds())
                }
            }
            val interactions = linked.map { it.id }.toSet()
            for (m in state.messages.values) {
                if ((m.turnId != null && m.turnId == row.turnId || m.interactionId in interactions) && past(m)) add(m.id)
            }
            for (source in toList()) mergedHistory[source]?.let(::addAll)
        }
    }
}

internal fun JSONObject.only(vararg keys: String): JSONObject = JSONObject().also { out ->
    for (key in keys) if (has(key)) out.put(key, get(key))
}

internal fun JSONObject.originIds(): Set<Long> {
    val origins = optJSONObject("fieldOrigins") ?: return emptySet()
    return origins.keys().asSequence().mapNotNull { key ->
        origins.optJSONObject(key)?.optLong("messageId")?.takeIf { it > 0 }
    }.toSet()
}
