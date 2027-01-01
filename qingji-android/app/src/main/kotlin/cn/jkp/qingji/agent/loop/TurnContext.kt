package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.isInlineQuestion
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionType
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject

/** 生命周期仅限同一回合。模型能提出引用，实际是否可用由本地检查。 */
internal class TurnContext(private val repo: TurnRepository, private val turn: SessionTurn) {
    val canConfirm = turn.captureId==null && turn.resumeMessageId==null && turn.roundCount==0 &&
        JSONObject(turn.params!!).let { it.has("reviewedCards") && !it.has("inputSource") && !it.has("retryOriginal") }
    private val presented = mutableSetOf<Long>()
    var typedIds: List<Long> = emptyList()
        private set
    val visibleUserIds: Set<Long> get() = presented.toSet()
    val tools = historyTools { read ->
        repo.inspectSession(turn.conversationId) { state ->
            val memory = ConversationMemory(state,turn)
            if (memory.sameProtocol()) read(memory) else JSONObject().put("error","stale_context")
        }
    }
    /** 按消息事实决定有哪些可用的交互对象，不分析用户原话。具体 ID 和版本仍在事务内校验。 */
    suspend fun openInteractions() = repo.inspectSession(turn.conversationId) { state ->
        val memory = ConversationMemory(state,turn)
        val pending = memory.cards.filter { it.decisionStatus==DecisionStatus.Pending }
        val typed = memory.inputs.filter { it.actionKey==null && it.kind=="message" && it.status=="complete" }
        typedIds = typed.map { it.id }
        OpenInteractions(pending.any { it.type==InteractionType.Proposal },pending.any { it.isInlineQuestion },typedIds,
            memory.cards.any { it.isInlineQuestion })
    }

    fun accepts(name: String) = name == SEARCH_HISTORY || name == GET_HISTORY

    /** 工具声明需要展示目录。预读过程不把本次预算外的旧原文授予模型。 */
    suspend fun catalog(extra: JSONArray = JSONArray()) =
        repo.inspectSession(turn.conversationId) { state ->
            ConversationMemory(state,turn).protocol(extra)?.let(StructuredTurnSupport::catalog)
        }

    suspend fun request(
        definitions: JSONArray, extra: JSONArray = JSONArray(),
        system: (JSONArray) -> String = { AgentPrompt.system(turn,emptyList(),StructuredTurnSupport.catalog(it)) },
    ): JSONArray? {
        val result = repo.inspectSession(turn.conversationId) { state ->
            ConversationMemory(state,turn).compose(definitions,extra,system)
        } ?: return null
        presented.addAll(result.visibleUserIds)
        return result.messages
    }
}

internal data class OpenInteractions(
    val proposal: Boolean, val question: Boolean, val typed: List<Long> = emptyList(), val priorQuestion: Boolean = false,
)

internal data class ContextPacket(val messages: JSONArray, val visibleUserIds: Set<Long>)

private fun JSONObject.promptBudget(tools: JSONArray): Int {
    val window = optLong("max",65536L).coerceIn(1,Int.MAX_VALUE.toLong()).toInt()
    return window - (window/5).coerceIn(384,8192) - estimate(tools.toString())
}

private fun systemCost(system: String) = if (system.isEmpty()) 0 else
    estimate(JSONObject().put("role","system").put("content",system).toString()) + 11

/** 请求发出前再扣除真实动态系统提示（类别与展示目录等）。内部消息已带 system 时传空串。 */
internal fun fitsContextWindow(turn: SessionTurn, system: String, history: JSONArray, tools: JSONArray): Boolean {
    val prompt = systemCost(system)
    return estimate(history.toString()).toLong()+10L*history.length()+prompt <=
        JSONObject(turn.params ?: "{}").promptBudget(tools)
}

/** 新回合仅重放自身完整协议。历史问答和业务操作由投影表达，不拼进 tool_calls。 */
private fun ConversationMemory.protocol(extra: JSONArray): JSONArray? {
    if (!sameProtocol()) return null
    val result = JSONArray()
    val pending = mutableSetOf<String>()
    fun append(message: JSONObject): Boolean {
        val next = ModelContextBuilder.sanitize(message)
        when (next.optString("role")) {
            "tool" -> if (!pending.remove(next.optString("tool_call_id"))) return false
            "assistant", "user" -> {
                if (pending.isNotEmpty()) return false
                val calls = next.optJSONArray("tool_calls")
                if (calls != null) for (i in 0 until calls.length()) {
                    val id = calls.optJSONObject(i)?.optString("id").orEmpty()
                    if (id.isBlank() || !pending.add(id)) return false
                }
            }
            else -> return false
        }
        result.put(next)
        return true
    }
    for (input in inputs) {
        if (input.content.isNullOrBlank()) return null
        result.put(JSONObject().put("role","user").put("content",input.content))
    }
    for (row in currentProtocol()) {
        val payload = row.payload ?: return null
        if (!append(JSONObject(payload))) return null
    }
    for (i in 0 until extra.length()) if (!append(extra.getJSONObject(i))) return null
    return result.takeIf { pending.isEmpty() }
}

private fun JSONArray.readUserIds(memory: ConversationMemory): Set<Long> = buildSet {
    val calls = mutableMapOf<String,String>()
    val fragments = mutableMapOf<Long, MutableMap<Int,String>>()
    for (i in 0 until length()) {
        val message = getJSONObject(i)
        val functions = message.optJSONArray("tool_calls")
        if (functions != null) for (j in 0 until functions.length()) {
            val call = functions.getJSONObject(j)
            calls[call.optString("id")] = call.optJSONObject("function")?.optString("name").orEmpty()
        }
        if (message.optString("role") != "tool" || calls.remove(message.optString("tool_call_id")) != GET_HISTORY) continue
        val body = runCatching { JSONObject(message.getString("content")) }.getOrNull() ?: continue
        val rows = body.optJSONArray("items") ?: continue
        for (j in 0 until rows.length()) {
            val row = rows.optJSONObject(j) ?: continue
            if (!row.has("text")) continue
            val source = memory.previous(row.optLong("messageId")) ?: continue
            if (source.role != "user") continue
            fragments.getOrPut(source.id) { mutableMapOf() }[row.optInt("offset")] = row.getString("text")
        }
    }
    for ((id, parts) in fragments) {
        val source = memory.previous(id) ?: continue
        val original = memory.bodies(listOf(source)).single().content ?: continue
        var end = 0
        for ((offset,text) in parts.toSortedMap()) {
            if (offset != end || !original.startsWith(text,offset)) break
            end += text.length
        }
        if (end == original.length && end > 0) add(id)
    }
}

/** 工具声明、系统提示、协议开销和输出共享窗口。原文或显式引用装不下时禁止用残缺片段执行。 */
internal fun ConversationMemory.compose(
    definitions: JSONArray, extra: JSONArray = JSONArray(),
    system: (JSONArray) -> String = { AgentPrompt.system(turn,emptyList(),StructuredTurnSupport.catalog(it)) },
): ContextPacket? {
    if (inputs.isEmpty()) return null
    val budget = params.promptBudget(definitions)
    val protocol = protocol(extra) ?: return null
    val limit = budget - systemCost(system(protocol))
    assemble(protocol,limit)?.let { return it }
    // 旧读取压缩后可展示的目录也会变化。重新计量，不按原始目录扣两次。
    val smaller = protocol.reduceReads(limit) ?: return null
    return assemble(smaller,budget-systemCost(system(smaller)))
}

private fun ConversationMemory.assemble(protocol: JSONArray, limit: Int): ContextPacket? {
    val cost = estimate(protocol.toString()) + 10*(protocol.length()+1)
    if (cost >= limit) return null
    val metadata = JSONObject().put("kind","conversation_context").put("historicalFactsOnly",true)
        .put("currentInputs",JSONArray(inputs.map(::inputInfo))).put("activeReference",activeReference)
        .put("resumingOriginalInput",resumed)
    val projection = ContextProjection(this,metadata,limit-cost)
    if (!projection.collect()) return null
    val messages = JSONArray().put(assistant(metadata.toString()))
    for (i in 0 until protocol.length()) messages.put(protocol.getJSONObject(i))
    if (estimate(messages.toString())+10*messages.length() > limit) return null
    val visible = inputs.map { it.id }.toSet() + projection.visible + protocol.readUserIds(this)
    return ContextPacket(messages,visible)
}

/** 仅可重查的读取允许压缩。保留调用与回执；执行结果、错误、授权、当前原话不得裁切。 */
private fun JSONArray.reduceReads(limit: Int): JSONArray? {
    var cost = estimate(toString()) + 10*(length()+1)
    val compacted = JSONArray()
    val active = mutableMapOf<String,String>()
    var changed = false
    // 尚未展示给模型的最后一批历史页不能被压成空结果，否则同一游标再读也不会前进。
    val lastCall = (length()-1 downTo 0).firstOrNull { getJSONObject(it).has("tool_calls") } ?: return null
    for (i in 0 until length()) {
        val wire = getJSONObject(i)
        val calls = wire.optJSONArray("tool_calls")
        if (calls != null) for (k in 0 until calls.length()) {
            val call = calls.getJSONObject(k)
            active[call.getString("id")] = call.optJSONObject("function")?.optString("name").orEmpty()
        }
        val name = active.remove(wire.optString("tool_call_id")).orEmpty()
        val history = name in setOf(SEARCH_HISTORY,GET_HISTORY)
        if (wire.optString("role")=="tool" && (name.startsWith("query_") ||
            name=="search" || history && i<lastCall) && (!changed || cost > limit*2L/3)) {
            val raw = wire.getString("content")
            val value = runCatching { JSONObject(raw) }.getOrNull()
            if (value!=null && !value.has("error") && !value.has("status") &&
                (value.has("items") || value.has("chart_spec") || value.optBoolean("overview")) && estimate(raw)>300) {
                val reduced = value.only("scope","historical","count","count_at_least","query","nextBeforeSeq")
                    .put("coverage","truncated").put("truncated",true)
                    .put("hint","已压缩；如需明细，请缩小范围重新读取。")
                val replacement = JSONObject(wire.toString()).put("content",reduced.toString())
                val saved = estimate(wire.toString())-estimate(replacement.toString())
                if (saved > 0) {
                    compacted.put(replacement)
                    cost -= saved
                    changed = true
                    continue
                }
            }
        }
        compacted.put(wire)
    }
    return compacted.takeIf { changed }
}
