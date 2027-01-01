package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionProposal
import org.json.JSONObject

/** 只从手动编辑入口调用。新类型必须重新审阅，不继承自动执行资格。 */
internal suspend fun PendingDraft.convertNewRecord(
    row: SessionProposal, destination: String, records: BusinessRecords, now: Long,
): SessionProposal {
    require(rows.singleOrNull()==row && row.targetId==null && row.status=="placed" && turn.usesCurrentProtocol)
    val payload = JSONObject(row.payload)
    val old = payload.getJSONObject("after")
    val next = when (row.tool to destination) {
        "propose_task" to "idea" -> JSONObject().put("content",
            listOf(old.getString("title"),old.optString("note")).filter { it.isNotBlank() }.joinToString("\n"))
        "propose_idea" to "task" -> {
            val title = old.optString("title")
            val body = old.getString("content")
            JSONObject().put("title",title.ifBlank { body }).apply {
                if (title.isNotBlank()) put("note",body)
            }
        }
        else -> throw IllegalArgumentException("只能切换未保存的单项待办或想法。")
    }
    records.normalize(destination,next)
    val origins = JSONObject()
    next.keys().forEach { key ->
        origins.put(key,JSONObject().put("source",if (key=="timestamp") "default" else "manual")
            .put("interactionId",card.id).put("revision",card.revision+1))
    }
    listOf("pendingTime","pendingPeriod","pendingReminder","period").forEach { payload.remove(it) }
    payload.put("after",next).put("fieldOrigins",origins).put("operationOrigins",JSONObject()).put("explicit",false)
    return row.copy(tool="propose_$destination",targetType=destination,payload=payload.toString(),updateTime=now)
}
