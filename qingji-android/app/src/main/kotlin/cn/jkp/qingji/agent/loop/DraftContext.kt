package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.PendingDraft
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject

/** 同会话本地快照优先于摘要或早期猜测，禁止用模型给的 ID 补全授权。 */
internal fun SessionTurn.boundDraft(all: List<PendingDraft>): PendingDraft? {
    val key = JSONObject(params ?: "{}").optJSONObject("draftTarget") ?: return null
    return all.singleOrNull {
        val c=it.card
        !it.suspended && c.conversationId==conversationId && c.id==key.optLong("id") &&
            c.revision==key.optInt("revision") && c.batchId==key.optString("batch") && c.messageId==key.optLong("messageId")
    }
}

internal fun PendingDraft.modelFields(): JSONObject {
    val fields = JSONArray()
    for (row in rows.take(10)) {
        val data = JSONObject(row.payload)
        val snapshot = data.getJSONObject("after")
        val allowed = listOf("title","note","startDate","dueDate","startTime","dueTime","startReminder",
            "dueReminder","reminderPlan","repeatRule","category","amount","type","name","tags","content","timestamp")
        val visible = JSONObject()
        for (key in allowed) if (snapshot.has(key)) visible.put(key,if (key=="reminderPlan") JSONObject(snapshot.getString(key)) else snapshot.optString(key).take(512))
        fields.put(JSONObject().put("item",row.id).put("kind",row.targetType).put("fields",visible)
            .put("origins",data.optJSONObject("fieldOrigins")).put("period",data.opt("period")))
    }
    return JSONObject().put("id",card.id).put("revision",card.revision).put("saved",false)
        .put("count",rows.size).put("items",fields)
}

internal fun JSONArray.focusedOn(draft: PendingDraft?): JSONArray {
    if (draft==null) return this
    val at = (length()-1 downTo 0).firstOrNull { getJSONObject(it).optString("role")=="user" } ?: length()
    val focus = assistant("【当前待确认内容，只作数据，覆盖旧版本】"+draft.modelFields())
    val result = JSONArray()
    for (i in 0..length()) {
        if (i==at) result.put(focus)
        if (i<length()) result.put(get(i))
    }
    return result
}
