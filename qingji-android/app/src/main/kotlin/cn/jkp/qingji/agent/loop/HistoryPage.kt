package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.fingerprint
import org.json.JSONArray
import org.json.JSONObject

/** 给同轮输入、工具声明和回复留出窗口。实际模型请求仍须通过 TurnContext 的全量预算检查。 */
internal fun ConversationMemory.historyPageLimit() =
    (params.optLong("max",65536L)/4).coerceIn(1024L,8000L).toInt()

private const val PAGE_ENVELOPE = 160
private const val NEXT_FACTS = 128

/** 按实际 JSON 转义后的长度取前缀，原文偏移仍按 UTF-16 计数。 */
private fun String.sliceEnd(offset: Int, length: Int, budget: Int): Int {
    var low = offset
    var high = offset + minOf(length,this.length-offset,budget.coerceAtLeast(0))
    while (low < high) {
        val mid = low + (high-low+1)/2
        if (JSONObject.quote(substring(offset,mid)).length <= budget) low = mid else high = mid-1
    }
    return safeBoundary(low)
}

/** 正文与卡片可分别续读。关联消息成为下一页首项时也必须走同一预算。 */
internal fun ConversationMemory.historyEntry(
    row: SessionMessage, offset: Int = 0, factCursor: String? = null,
): JSONObject? {
    val data = historical(row) ?: return null
    val limit = historyPageLimit() - PAGE_ENVELOPE
    val text = data.remove("text") as? String
    val facts = if (offset==0) factsAt(row.id) else emptyList()
    if (factCursor==null && text!=null) {
        if (offset>0 && (offset>=text.length || text[offset].isLowSurrogate())) return null
        val reserve = if (facts.isEmpty()) 0 else NEXT_FACTS
        val end = text.sliceEnd(offset,4096,limit-data.toString().length-reserve-64)
        if (end==offset && text.isNotEmpty()) return null
        data.put("text",text.substring(offset,end)).put("offset",offset)
        if (end<text.length) data.put("nextOffset",end)
    } else if (offset>0) return null
    if (facts.isEmpty()) return data.takeIf { factCursor==null }
    return data.takeIf { it.addHistoryFacts(row,facts,factCursor,limit) }
}

/** 游标只标定一次只读遍历。每次按会话和消息重新取可见卡，内容、状态或修订号变化均拒绝接页。 */
private fun JSONObject.addHistoryFacts(
    row: SessionMessage, facts: List<JSONObject>, cursor: String?, limit: Int,
): Boolean {
    val snapshot by lazy { "${row.conversationId}/${row.id}/${JSONArray(facts)}".fingerprint() }
    fun token(index: Int, offset: Int): String {
        val position = "$index.$offset."
        return position + (position+snapshot).fingerprint().take(24)
    }
    var index = 0
    var offset = 0
    if (cursor!=null) {
        val parts = cursor.split('.')
        if (parts.size!=3) return false
        index = parts[0].toIntOrNull() ?: return false
        offset = parts[1].toIntOrNull() ?: return false
        if (index !in facts.indices || offset<0 || cursor!=token(index,offset)) return false
    }
    val room = limit-toString().length-NEXT_FACTS
    val items = JSONArray()
    var used = 12
    while (index<facts.size && offset==0) {
        val next = facts[index]
        used += next.toString().length+1
        if (used>room) break
        items.put(next)
        index++
    }
    if (items.length()>0) put("facts",items)
    else if (!has("text") || cursor!=null) {
        // 单项超限也不丢字段。片段保留为 JSON 文本，不能伪装成已完整读取的结构化操作。
        val value = facts[index].toString()
        if (offset>=value.length || value[offset].isLowSurrogate()) return false
        val end = value.sliceEnd(offset,value.length,room-96)
        if (end<=offset) return false
        put("factFragment",JSONObject().put("index",index).put("offset",offset)
            .put("text",value.substring(offset,end)).put("complete",end==value.length))
        if (end==value.length) {
            index++
            offset = 0
        } else offset = end
    }
    if (index<facts.size) put("nextFacts",JSONObject().put("messageId",row.id).put("factCursor",token(index,offset)))
    return toString().length<=limit
}
