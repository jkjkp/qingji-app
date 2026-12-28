package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.data.conversation.exactLong
import cn.jkp.qingji.domain.interaction.completionHeading
import cn.jkp.qingji.domain.interaction.proposalAction
import org.json.JSONObject

internal const val CHAT_WINDOW = 400

internal data class ChatSlice(
    val depth: Int = 0,
    val start: Int = 0,
    val end: Int = 0,
    val total: Int = 0,
    val epoch: Any? = null,
    val messages: List<SessionMessage> = emptyList(),
    val summaries: Int = 0,
    val interactions: List<SessionInteraction> = emptyList(),
    val turn: SessionTurn? = null,
    val cards: List<SessionProposal> = emptyList(),
)

/** 只由当前页面持有，在会话锁内读取。重放、恢复、压缩和回合重绑会使旧游标失效。 */
internal class ChatWindow {
    private var last = ChatSlice()
    private var historyEpoch: Any? = null
    private var interactionEpoch: Any? = null
    private var proposalEpoch: Any? = null
    private var end = 0

    fun read(state: SessionState, limit: Int, skip: Int = 0): ChatSlice {
        require(limit >= 0 && skip >= 0)
        val next = (state.historySize - skip).coerceAtLeast(0)
        val turn = state.pendingTurn ?: state.turns[state.maxTurn]
        val rows = readRange(state, limit, next)
        val interactions = if (interactionEpoch === state.interactionEpoch && proposalEpoch === state.proposalEpoch)
            last.interactions else state.interactions.values.map { it.forHistory(state) }
        val cards = if (proposalEpoch === state.proposalEpoch) last.cards
            else state.proposals.values.filter { it.status == "placed" }
        end = next
        historyEpoch = state.historyEpoch
        interactionEpoch = state.interactionEpoch
        proposalEpoch = state.proposalEpoch
        last = ChatSlice(limit + skip - 1, next - rows.size, next, state.historySize, null,
            rows, state.summaryCount, interactions, turn, cards)
        return last
    }

    private fun readRange(state: SessionState, limit: Int, next: Int): List<SessionMessage> {
        val start = (next - limit).coerceAtLeast(0)
        val oldStart = end - last.messages.size
        if (historyEpoch !== state.historyEpoch || start >= end || next <= oldStart) return state.historyRange(start, next)
        if (end == next && oldStart == start) return last.messages
        // 翻页、追加新消息可以同时发生。只解码尚未读取的两端，保留中间不可变行。
        return buildList(next - start) {
            if (next > end) addAll(state.historyRange(end, next))
            addAll(last.messages.subList(maxOf(0, end - next), end - maxOf(start, oldStart)))
            if (start < oldStart) addAll(state.historyRange(start, oldStart))
        }
    }
}

/** 旧完成卡缺少操作方向。仅用同一提案的快照补齐展示，不改写历史，不查询当前任务。 */
private fun SessionInteraction.forHistory(state: SessionState): SessionInteraction {
    if (type != "proposal" || decisionStatus == "pending" || !definition.contains("\"complete_task\"")) return this
    val data = runCatching { JSONObject(definition) }.getOrNull() ?: return this
    val items = data.optJSONArray("items") ?: return this
    var changed = false
    for (index in 0 until items.length()) {
        val item = items.optJSONObject(index) ?: continue
        if (item.opt("tool") != "complete_task" || item.optString("action").isNotBlank()) continue
        val direction = runCatching {
            val row = state.proposals[item.exactLong("proposalId")] ?: return@runCatching null
            if (row.conversationId != conversationId || turnId == null || row.turnId != turnId ||
                batchId == null || row.batchId != batchId || row.tool != "complete_task" ||
                row.targetType != "task" || item.opt("targetType") != row.targetType ||
                row.targetId != item.exactLong("targetId")) return@runCatching null
            JSONObject(row.payload).proposalAction(row.tool)
        }.getOrNull()
        val summary = item.optString("summary")
        item.put("action", direction).put("summary", completionHeading(direction) + summary.removePrefix(summary.substringBefore('\n')))
        changed = true
    }
    return if (changed) copy(definition = data.toString()) else this
}
