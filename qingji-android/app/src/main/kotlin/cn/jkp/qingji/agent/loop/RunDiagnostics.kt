package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.draftLabel
import cn.jkp.qingji.data.conversation.isInlineQuestion
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.turnInputs
import cn.jkp.qingji.domain.interaction.DecisionStatus
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionType
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/** 只投影实际交给模型的本地标识。候选出现不代表本轮采纳或授权。 */
internal fun contextSummary(request: JSONArray, available: Int, visible: Int): String {
    val context = JSONObject(request.getJSONObject(0).getString("content"))
    fun ids(key: String, field: String, prefix: String): String {
        val items = context.optJSONArray(key) ?: return ""
        return (0 until minOf(items.length(),10)).mapNotNull {
            items.optJSONObject(it)?.optLong(field)?.takeIf { id -> id>0 }?.let { id -> prefix+id }
        }.joinToString(" ")
    }
    val candidates = listOf(ids("recentQuestions","interactionId","q"),ids("recentSubjects","proposalId","p"))
        .filter { it.isNotBlank() }.joinToString(" ")
    return "上下文 · 本轮累计可见 $visible 条原话 · $available 项能力" +
        if (candidates.isEmpty()) "" else " · 本次候选 $candidates"
}

internal fun resultSummary(bodies: List<String>): String {
    val rejected = bodies.map { JSONObject(it) }.filter { it.has("error") }
    val reasons = rejected.map {
        when (it.optString("code")) {
            "invalid_arguments" -> if (it.has("eligibleMessageIds")) "参数无效（清空依据）" else "参数无效"
            "invalid_amount" -> "金额精度错误"
            "stale_target" -> "原内容已变化"
            "read_failed" -> "读取失败"
            "stale_read", "stale_history" -> "读取范围已变化"
            "history_unavailable" -> "历史不可用"
            "invalid_request" -> "请求无效"
            else -> "未通过校验"
        }
    }.distinct()
    return "工具结果 · ${bodies.size} 项 · 拒绝 ${rejected.size} 项" +
        if (reasons.isEmpty()) "" else " · "+reasons.joinToString()
}

/** 从一次会话读取中核实关联。不能拿其他运行尚未确认的卡或最近几条文字猜测本次结果。 */
internal suspend fun TurnRepository.describeRun(turn: SessionTurn, trace: (SessionTurn,String)->Unit) {
    val line = try {
        inspectSession(turn.conversationId) { state ->
            if (state.turns[turn.id]!=turn) null else state.outcome(turn)
        }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { "本次关联不可用" }
    if (line!=null) trace(turn,line)
}

// 大会话重载后索引不含正文。按已落盘的消息类型和卡片归属判断，排除中间工具帧。
private val visibleMessageKinds = setOf("message","display","execution_result","undo_note")

private fun SessionState.outcome(turn: SessionTurn): String {
    val inputs = turnInputs(turn).mapTo(mutableSetOf()) { it.id }
    val replies = messages.values.filter { it.role=="assistant" && it.turnId==turn.id }
    val cards = interactions.values.filter { card ->
        (card.type==InteractionType.Proposal || card.isInlineQuestion) &&
            (card.responseMessageId in inputs || replies.any {
                it.id==card.messageId || it.interactionId==card.id && it.replyToMessageId==card.messageId
            })
    }
    val visible = replies.filter { it.kind in visibleMessageKinds ||
        cards.any { c -> c.messageId==it.id } }
    return buildString {
        if (inputs.isNotEmpty()) append("输入 ").append(inputs.joinToString(" ",limit=8) { "m$it" }).append(" · ")
        append(when {
            turn.abortRequested -> "已停止"
            turn.deferredCaptureId!=null -> "等待恢复"
            turn.lastError!=null -> "运行中断"
            turn.detachedDraft -> "已生成操作"
            turn.status=="terminal" -> "本轮结束"
            else -> "运行暂停"
        })
        if (visible.isNotEmpty()) append(" · 助手消息 ").append(visible.takeLast(5).joinToString(" ") { "m${it.id}" })
        for (card in cards.takeLast(6)) {
            append('\n').append(if (card.isInlineQuestion) "问卡 q" else "操作卡 c").append(card.id)
            append(" · 所属消息 m${card.messageId} · 版本 ${card.revision} · ").append(card.stateLabel())
            if (card.batchId==null) continue
            val rows = proposals.values.filter { it.batchId==card.batchId && it.turnId==card.turnId }
            if (rows.isNotEmpty()) append(" · 已执行 ${rows.count { it.status=="done" }} / ${rows.size}")
            rows.take(5).forEach { append("\n提案 p${it.id} ").append(it.sourceLabels()) }
        }
    }
}

private fun SessionInteraction.stateLabel() = when (executionStatus) {
    ExecutionStatus.Succeeded -> "执行成功"
    ExecutionStatus.PartiallySucceeded -> "部分成功"
    ExecutionStatus.Failed -> "执行失败"
    ExecutionStatus.Undone -> "已撤销"
    ExecutionStatus.PartiallyUndone -> "部分撤销"
    ExecutionStatus.Queued,ExecutionStatus.Running -> "正在执行"
    else -> when (decisionStatus) {
        DecisionStatus.Pending -> if (isInlineQuestion) "待回答" else "等待确认"
        DecisionStatus.Answered -> "已回答"
        DecisionStatus.Confirmed -> "已确认"
        DecisionStatus.Cancelled -> "已取消"
        DecisionStatus.Skipped -> "已跳过"
        else -> "已失效"
    }
}

private fun SessionProposal.sourceLabels(): String {
    val facts = JSONObject(payload).optJSONObject("fieldOrigins") ?: return ""
    return facts.keys().asSequence().mapNotNull { key ->
        val fact = facts.optJSONObject(key) ?: return@mapNotNull null
        val source = when (fact.optString("source")) {
            "user" -> "原话"
            "context" -> "上下文"
            "manual" -> "手改"
            "default" -> "默认"
            "model" -> "推断"
            else -> return@mapNotNull null
        }
        val id = fact.optLong("messageId").takeIf { it>0 && source=="原话" }
        draftLabel(key)+"·"+source+if (id!=null) " m$id" else ""
    }.take(16).joinToString(" ")
}
