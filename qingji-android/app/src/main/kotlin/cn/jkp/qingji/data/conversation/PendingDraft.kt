package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.Touch
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import cn.jkp.qingji.domain.interaction.answerTime
import cn.jkp.qingji.domain.interaction.draftPatch
import cn.jkp.qingji.domain.interaction.fixesReminderNote
import cn.jkp.qingji.domain.interaction.isVerification
import cn.jkp.qingji.domain.interaction.localNow
import cn.jkp.qingji.domain.interaction.reminderAnswer
import cn.jkp.qingji.domain.interaction.reminderNoteOnly
import cn.jkp.qingji.domain.interaction.reminderOnly
import org.json.JSONObject

internal suspend fun SessionTransaction.reviseDraft(
    row: SessionProposal, fields: Map<String,String>, records: BusinessRecords,
    interactions: InteractionRepository, now: Long, period: String? = null,
    source: String = "manual", sourceMessageId: Long? = null, origins: Map<String,String> = emptyMap(),
    feedbackTurn: Long? = row.turnId,
): String? {
    val card = state.interactions.values.single { it.batchId == row.batchId }
    val draft = state.requireDraft(card)
    val (changed,feedback) = draft.revised(row,fields,records,now,source,sourceMessageId,origins,period)
    record(changed)
    interactions.refreshSummary(this,changed)
    if (feedback != null && source != "user") draftFeedback(card,feedbackTurn,feedback,now)
    return feedback
}

internal data class DraftRevision(val row: SessionProposal, val feedback: String?)

/** 只准备内存中的候选，整张卡校验通过前不产生任何会话事件。 */
internal suspend fun PendingDraft.revised(
    row: SessionProposal, fields: Map<String,String>, records: BusinessRecords, now: Long,
    source: String, sourceMessageId: Long?, origins: Map<String,String>, period: String? = null, evidence: JSONObject? = null,
): DraftRevision {
    require(row in rows && row.status=="placed") { "内容已经变化，请重新打开。" }
    require(row.tool !in setOf("propose_delete","complete_task")) { "这项操作不能编辑。" }
    require(fields.isNotEmpty()) { "请指定要修改的字段。" }
    val payload = JSONObject(row.payload)
    val before = payload.getJSONObject("after")
    if (payload.has("pendingReminder") && fields.keys.any { it.endsWith("Time") || it.endsWith("Reminder") || it=="reminderPlan" }) {
        require(source!="model" || origins["reminderPlan"]=="user") { "请先说明提醒时间。" }
        if (source=="user" || fields.any { (key,value) ->
            (key.endsWith("Time") || key.endsWith("Reminder") || key=="reminderPlan") && value != before.optString(key)
        }) payload.remove("pendingReminder")
    }
    if (evidence==null || fields.keys.any { it.endsWith("Time") || it.endsWith("Date") }) {
        payload.remove("pendingTime")
        payload.remove("pendingPeriod")
    }
    val kind = requireNotNull(row.targetType)
    payload.applyDraftFields(kind,fields,records)
    if (fields.keys.any { it.endsWith("Time") || it.endsWith("Date") }) payload.remove("period")
    if (period != null) payload.put("period", period)
    val versioned = evidence!=null || payload.checkedProtocol()==3
    val feedback = if (turn.detachedDraft)
        payload.trackChanges(before,fields,source,sourceMessageId ?: card.messageId,origins,card.takeIf { versioned },evidence) else null
    return DraftRevision(row.copy(payload=payload.toString(),updateTime=now),feedback)
}

/** 可由本地处理的补充在同一会话事务内应用。复杂修改返回入口，按原卡版本继续。 */
internal suspend fun SessionTransaction.amendPending(
    turn: SessionTurn, text: String, records: BusinessRecords,
    interactions: InteractionRepository, now: Long, edit: String = text,
    allowDetach: Boolean = false,
): SessionTurn? {
    require(!turn.isV3) { "请使用当前对话的修改方式。" }
    val rows = state.proposals.values.filter { it.turnId == turn.id && it.status == "placed" }
    if (rows.isEmpty()) return null
    check(state.turns[turn.id] == turn && (state.activeTurn == turn ||
        (turn.detachedDraft && state.activeTurn == null))) { "操作已变化，请检查最新卡片" }
    val card = state.interactions.values.single { it.batchId == rows.first().batchId }
    check(card.decisionStatus == DecisionStatus.Pending && !card.draftSuspended) { "请先回到原来的事项。" }
    val input = edit.trim()
    if (Regex("(算了|取消|不要了|不改了|不保存了)[。！!]?").matches(input)) {
        interactions.decideIn(this,card.id,InteractionAction.Cancel,emptySet(),card.revision,input,"composer")
        return state.turns.getValue(turn.id)
    }
    fun append(role: String, message: String) {
        insert(SessionMessage(conversationId=state.id, turnId=turn.id, seq=state.lastSeq+1,
            role=role, kind=if (role=="user") "interaction_response" else "execution_result",
            status="complete", content=message, interactionId=card.id, replyToMessageId=card.messageId,
            createTime=now, updateTime=now))
    }
    val row = rows.singleOrNull()
    val payload = row?.let { JSONObject(it.payload) }
    val prompt = payload?.opt("pendingTime") as? String
    val period = payload?.opt("pendingPeriod") as? String
    val reply = if (prompt!=null) answerTime(input,period,prompt) else input
    val reminder = if (row?.targetType=="task" && row.tool in setOf("propose_task","propose_edit"))
        reminderAnswer(requireNotNull(payload).getJSONObject("after"),input,localNow(now),payload.optJSONObject("pendingReminder"))
        else null
    val patch = rows.firstNotNullOfOrNull {
        val p = JSONObject(it.payload)
        val current = p.getJSONObject("after")
        val kind = it.targetType.orEmpty()
        draftPatch(kind,current,reply,localNow(now),period ?: p.opt("period") as? String)
            ?: if (reply!=input) draftPatch(kind,current,input,localNow(now)) else null
    }
    val actual = if (row?.targetId!=null && row.targetType in setOf("task","entry","idea") &&
        (patch!=null || reminder!=null || isVerification(input))) {
        try { records.snapshot(requireNotNull(row.targetType),row.targetId) }
        catch (_: IllegalArgumentException) { null }
    } else null
    val feedback = when {
        isVerification(input) -> {
            val current = if (row?.targetType=="task" && row.targetId!=null) when {
                actual==null -> "原待办已不存在。"
                actual.optString("dueDate").isBlank() && actual.optString("startDate").isBlank() &&
                    actual.optString("repeatRule").isBlank() -> "当前待办未安排日期。"
                else -> "当前记录请查看待办详情。"
            } else ""
            "这次操作还没确认，尚未保存。$current"
        }
        Regex("另一条|换一条|不是这条|上一条").matches(input) -> "请说出要修改的记录名称，或取消这张卡。"
        Regex("确认(修改|添加|保存)?|设置一下|就这样|好的?").matches(input) -> "请在卡片上确认。"
        row==null && reminderOnly(input) -> "想给哪项待办设置提醒？请说出它的名称。"
        reminder!=null && row!=null && payload!=null -> try {
            records.verifyDraft(listOf(row))
            val old = payload.getJSONObject("after")
            val source = payload.optJSONObject("fieldOrigins")?.optJSONObject("note")
            val clearNote = fixesReminderNote(input) && reminderNoteOnly(old.optString("note")) &&
                source?.optString("source") !in setOf("manual","context") &&
                (source == null || source.optLong("messageId")==payload.optLong("sourceMessageId"))
            val correction = if (clearNote) mapOf("note" to "") else emptyMap()
            if (reminder.pending!=null) {
                if (clearNote) {
                    payload.applyDraftFields("task",correction,records)
                    payload.trackChanges(old,correction,"user",state.maxMessage+1,emptyMap())
                }
                payload.remove("pendingTime")
                payload.remove("pendingPeriod")
                payload.put("pendingReminder",reminder.pending)
                val waiting = row.copy(payload=payload.toString(),updateTime=now)
                record(waiting)
                interactions.refreshSummary(this,waiting)
                (if (clearNote) "已去掉备注里的提醒要求。" else "") + reminder.question
            } else reviseDraft(row,reminder.fields + correction,records,interactions,now,source="user",
                sourceMessageId=state.maxMessage+1) ?: "已调整提醒，请核对后确认。"
        } catch (e: IllegalArgumentException) {
            e.message?.takeIf { it.any { c -> c in '一'..'鿿' } } ?: "提醒还没改，请核对日期和时间。"
        }
        row == null -> "你想调整哪一项？请告诉我名称。"
        row.tool !in setOf("propose_task","propose_entry","propose_idea","propose_edit") ->
            "这项操作不能直接编辑。可以取消后再告诉我怎么改。"
        patch == null -> {
            if (allowDetach && !turn.detachedDraft) {
                // 进入仅允许更新原卡的回合前，先闭合旧协议。原版本、确认权和消息锚点保持不变。
                state.requireDraft(card)
                detach(turn,rows,now)
                record(card.copy(blocking=false,updatedTime=now))
            }
            return null
        }
        patch.question != null -> {
            if (patch.options.isNotEmpty()) {
                val next = requireNotNull(payload).put("pendingTime",reply).put("pendingPeriod",patch.hint)
                val waiting = row.copy(payload=next.toString(),updateTime=now)
                record(waiting)
                interactions.refreshSummary(this,waiting)
            }
            "原内容未变。" + patch.question + patch.options.joinToString("、")
        }
        row.targetId != null && actual?.toString() != payload!!.getJSONObject("before").toString() -> "原记录已变化，请取消后重新选择。"
        else -> try {
            reviseDraft(row,patch.fields,records,interactions,now,patch.hint,source="user",sourceMessageId=state.maxMessage+1)
        } catch (e: IllegalArgumentException) {
            val reason=e.message?.takeIf { it.length<=70 && it.any { ch -> ch in '一'..'鿿' } }
            "原内容未变。" + (reason ?: "内容无效，请检查时间、金额或已有类别。")
        }
    }
    append("user", text)
    if (feedback != null) append("assistant",feedback)
    record(Touch(now,now))
    return turn
}
