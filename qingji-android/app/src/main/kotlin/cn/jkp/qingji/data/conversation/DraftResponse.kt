package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.domain.interaction.InteractionAction
import org.json.JSONObject
import cn.jkp.qingji.domain.interaction.taskReminders
import cn.jkp.qingji.domain.interaction.reviewText
import cn.jkp.qingji.domain.interaction.reminderAnswer

private fun PendingDraft.boundarySummary(): String {
    val one = rows.singleOrNull() ?: return "这里有 ${rows.size} 项，请逐项核对。"
    val data = JSONObject(one.payload)
    val fields = data.getJSONObject("after")
    val title = listOf("title","content","name","category").firstNotNullOfOrNull {
        fields.optString(it).takeIf(String::isNotBlank)
    }.orEmpty().take(40)
    val facts = listOf("start","due").mapNotNull { edge ->
        val date = fields.optString(edge+"Date")
        val time = fields.optString(edge+"Time")
        if (date.isEmpty() && time.isEmpty()) null else
            (if (edge=="start") "开始" else "截止") + listOf(date,time).filter(String::isNotEmpty).joinToString(" ")
    }
    val blank = if (fields.has("startDate") && fields.optString("dueDate").isBlank()) "，没有设置截止时间" else ""
    val alerts = if (fields.has("reminderPlan")) "，提醒设置为" + fields.taskReminders().reviewText() else ""
    return (listOf("「$title」")+facts).joinToString("，") + blank + alerts + "。"
}

internal suspend fun SessionTransaction.respondToDraft(
    card: SessionInteraction, raw: String, mode: String, edit: String, field: String?, itemId: Long?,
    records: BusinessRecords, interactions: InteractionRepository, now: Long,
): SessionTurn? {
    val item = state.requireDraft(card,allowSuspended=mode in setOf("restore","cancel"))
    require(!item.turn.isV3) { "请使用当前对话的修改方式。" }
    require(state.activeTurn==null || state.activeTurn==item.turn) { "请先结束上一轮操作。" }
    if (mode=="cancel") {
        interactions.decideIn(this,card.id,InteractionAction.Cancel,emptySet(),card.revision,raw,"composer")
        return state.turns.getValue(item.turn.id)
    }
    fun respond(feedback:String) : SessionTurn {
        insert(SessionMessage(conversationId=state.id,turnId=item.turn.id,seq=0,role="user",
            kind="interaction_response",status="complete",content=raw,replyToMessageId=card.messageId,
            interactionId=card.id,createTime=now,updateTime=now))
        draftFeedback(card,item.turn.id,feedback,now)
        return state.turns.getValue(item.turn.id)
    }
    when (mode) {
        "restore", "park" -> {
            val parked = mode=="park"
            if (item.suspended!=parked) switchDraft(card,parked,records,now)
            return respond(if (parked) "好，先放一放。还没有保存。" else "我们接着看这件事。" + item.boundarySummary())
        }
        "question" -> {
            val last = state.recent(8).firstOrNull { it.role=="assistant" && it.interactionId==card.id }?.content
            val why = if (last?.contains("未变")==true) "上次调整没有生效。" + last.substringAfter("未变。").take(90)
                else ""
            return respond(why+item.boundarySummary()+item.explainTime(raw))
        }
        "suggest" -> return respond("我建议先按这个安排。" + item.boundarySummary())
    }
    if (field!=null) {
        val row = item.rows.singleOrNull { it.id==itemId || itemId==null }
            ?: return respond("你想改哪一项？")
        val value = edit.trim().replace(Regex("^(改为|改成|换成|设为)"),"")
        val fields = when {
            value in setOf("删除","清空","去掉") -> mapOf(field to "")
            field=="reminderPlan" -> {
                val after = JSONObject(row.payload).getJSONObject("after")
                val rawTime = when {
                    value in setOf("关闭","关","不要") -> "不用提醒"
                    "提醒" in value -> value
                    else -> value + "提醒"
                }
                val next = reminderAnswer(after,rawTime,cn.jkp.qingji.domain.interaction.localNow(now),JSONObject())
                if (next==null || next.fields.isEmpty() || next.fields.keys.any { it.endsWith("Time") || it.endsWith("Date") })
                    return respond(next?.question?.takeIf(String::isNotEmpty) ?: "请明确要提醒的时间。")
                next.fields
            }
            field.endsWith("Reminder") -> mapOf(field to when (value) {
                "打开","开启","开" -> "true"
                "关闭","关","不要" -> "false"
                else -> return respond("请选择开启或关闭提醒。")
            })
            field.endsWith("Time") || field.endsWith("Date") -> {
                val after = JSONObject(row.payload).getJSONObject("after")
                val edge = if (field.startsWith("start")) "start" else "due"
                val other = if (edge=="start") "due" else "start"
                for (suffix in listOf("Date","Time")) after.remove(other+suffix)
                val patch = cn.jkp.qingji.domain.interaction.draftPatch("task",after,value,
                    cn.jkp.qingji.domain.interaction.localNow(now)) ?: return respond("请明确要修改的日期或时间。")
                if (patch.question!=null) return respond(patch.question)
                if (patch.fields.keys.any { it !in setOf("startDate","startTime","dueDate","dueTime") } ||
                    patch.fields.keys.map { it.takeWhile(Char::isLowerCase) }.distinct().size!=1)
                    return respond("引用了单个时间字段，请移除引用后再修改完整区间。")
                patch.fields.mapKeys { (k,_) -> k.replace(other,edge) }
            }
            else -> mapOf(field to value)
        }
        val feedback = try {
            records.verifyDraft(listOf(row))
            reviseDraft(row,fields,records,interactions,now,source="user",sourceMessageId=state.maxMessage+1)
        } catch (e: IllegalArgumentException) {
            "内容未变。" + (e.message?.takeIf { it.any { c -> c in '一'..'鿿' } } ?: "请核对"+draftLabel(field)+"。")
        }
        return respond(feedback ?: "已调整，等你确认。")
    }
    return amendPending(item.turn,raw,records,interactions,now,edit,allowDetach=true)
}

private fun PendingDraft.explainTime(raw:String):String {
    val payload=rows.singleOrNull()?.let { JSONObject(it.payload) } ?: return ""
    val time = Regex("[0-9]{1,2}[:：][0-9]{2}").find(raw)?.value?.replace('：',':')
    val origins=payload.optJSONObject("fieldOrigins")
    val after=payload.getJSONObject("after")
    val field=listOf("startTime","dueTime").firstOrNull { after.optString(it).isNotBlank() &&
        (time==null || after.optString(it)==time) }
    if (field==null) return if (time==null) "" else "当前没有这个时刻，也无法确认它的来源。"
    return when (origins?.optJSONObject(field)?.optString("source")) {
        "manual" -> "这个时刻来自你在卡片里的手动编辑。"
        "user" -> "这个时刻来自你提供的时间。"
        "context" -> "这里沿用的是之前的安排。"
        "model" -> "这个时刻由助手推断，请核对。"
        else -> "这个时刻的来源暂时无法核实。"
    }
}
