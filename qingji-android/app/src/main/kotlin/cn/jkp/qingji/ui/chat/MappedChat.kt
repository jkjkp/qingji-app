package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal

/** 以完整回合作为映射单位。保留未合并的工具行，窗口边界变化时重新组合图表与引用。 */
internal class MappedChat(
    val cid: String,
    val entries: List<ChatEntry>,
    private val rows: List<SessionMessage> = emptyList(),
    private val interactions: List<SessionInteraction> = emptyList(),
    private val live: Map<String, List<SessionProposal>> = emptyMap(),
    private val raw: List<ChatEntry> = emptyList(),
) {
    fun update(
        next: List<SessionMessage>,
        widgets: List<SessionInteraction>,
        cards: Map<String, List<SessionProposal>>,
    ): MappedChat {
        val dirty = hashSetOf<Long?>()
        val old = rows.indices.associateBy { rows[it].id }
        val byId = next.associateBy { it.id }
        for (row in rows) if (byId[row.id] !== row) dirty.add(row.turnId)
        for (row in next) if (old[row.id]?.let(rows::get) !== row) dirty.add(row.turnId)
        if (interactions != widgets || live != cards) {
            val before = interactions.associateBy { it.id }
            val after = widgets.associateBy { it.id }
            for (widget in interactions + widgets) {
                if (before[widget.id] == after[widget.id] && live[widget.batchId] == cards[widget.batchId]) continue
                dirty.add(widget.turnId)
                next.filter { it.interactionId==widget.id }.forEach { dirty.add(it.turnId) }
                byId[widget.messageId]?.let { dirty.add(it.turnId) }
            }
        }
        // 非连续的同一回合仍需看到中间的回合边界，保持引用去重规则。
        val affected = next.filter { it.turnId in dirty }
        val first = next.indexOfFirst { it.turnId in dirty }
        val last = next.indexOfLast { it.turnId in dirty }
        val input = if (affected.isNotEmpty() && last - first + 1 != affected.size) {
            val groups = next.indices.filter { it == 0 || next[it].turnId != next[it - 1].turnId }
                .map { next[it].turnId }.filter { it in dirty }
            if (groups.distinct().size != groups.size) next else affected
        } else affected
        val updated = if (input.isEmpty()) emptyList() else mapMessages(input, widgets, cards)
        var cursor = 0
        val result = if (input === next) updated else next.map {
            if (it.turnId in dirty) updated[cursor++] else raw[old.getValue(it.id)]
        }
        return MappedChat(cid, result.forReading(next), next, widgets, cards, result)
    }
}
