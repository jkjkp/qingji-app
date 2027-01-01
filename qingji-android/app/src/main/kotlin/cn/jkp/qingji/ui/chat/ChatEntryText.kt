package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import org.json.JSONObject

/** 历史卡片的状态说明；只有待操作为空，其余都给出可读结果。 */
internal fun statusLabel(row: SessionInteraction): String = when (row.decisionStatus) {
    "pending" -> ""
    "answered" -> "已回答"
    "confirmed" -> when (row.executionStatus) {
        "queued" -> "待执行"
        "running" -> "执行中"
        "succeeded" -> "已完成"
        "partially_succeeded" -> "部分完成"
        "failed" -> "执行失败"
        "undone" -> "已撤销"
        "partially_undone" -> "部分撤销"
        else -> "已确认"
    }
    "cancelled" -> "已取消"
    "skipped" -> "已跳过"
    "superseded" -> "已替代"
    "expired" -> "已失效"
    else -> ""
}

/** 执行结果的人话总结；未执行或被取代时不显示，避免与状态重复。 */
internal fun resultText(row: SessionInteraction): String {
    if (row.decisionStatus in setOf("pending", "cancelled", "skipped", "superseded", "expired")) return ""
    if (row.executionStatus !in setOf("succeeded", "partially_succeeded", "undone", "partially_undone")) return ""
    return runCatching {
        val data = JSONObject(requireNotNull(row.result))
        val operation = JSONObject(row.definition).optString("operation")
        val verb = when (operation) {
            "propose_delete" -> "已删除"
            "complete_task" -> "已完成"
            "propose_edit" -> "已修改"
            "propose_label" -> "已处理"
            else -> "已保存"
        }
        listOfNotNull(
            data.optInt("done").takeIf { it > 0 }?.let { verb + " " + it + " 项" },
            data.optInt("skipped").takeIf { it > 0 }?.let { "已跳过 " + it + " 项" },
            data.optInt("undone").takeIf { it > 0 }?.let { "已撤销 " + it + " 项" },
        ).joinToString("，")
    }.getOrDefault("")
}

/** 仅调整阅读顺序。空工具行不占间距，同轮紧邻的来源附在回答末尾。 */
internal fun List<ChatEntry>.forReading(rows: List<SessionMessage>): List<ChatEntry> {
    val turns = rows.associate { it.id to it.turnId }
    // 补充、核实和失败回执只关联原消息。即使原卡不在这一页，也不能搬动或复制它。
    val result = mutableListOf<ChatEntry>()
    for (entry in this) {
        if (entry.blocks.isEmpty() && !entry.user) continue
        if (entry.role=="assistant" && entry.blocks.any { it is ChatBlock.Structured || it is ChatBlock.Text } && turns[entry.id] != null) {
            val sources = result.takeLastWhile {
                it.role == "tool" && turns[it.id] == turns[entry.id] &&
                    it.blocks.all { block -> block is ChatBlock.Observation }
            }
            repeat(sources.size) { result.removeAt(result.lastIndex) }
            result += if (sources.isEmpty()) entry else entry.copy(blocks = entry.blocks + combineSources(sources.flatMap { it.blocks }))
        } else result += entry
    }
    // 尚未生成正文、暂停或翻页截断时，仍只保留同一回合的一个来源入口。
    var end=result.size
    while (end>0) {
        val last=result[end-1]
        val owner=turns[last.id]
        if (last.role!="tool" || owner==null) { end--; continue }
        var first=end-1
        while (first>0 && result[first-1].role=="tool" && turns[result[first-1].id]==owner) first--
        if (end-first>1) {
            val blocks=combineSources(result.subList(first,end).flatMap { it.blocks })
            result[first]=result[first].copy(blocks=blocks)
            result.subList(first+1,end).clear()
        }
        end=first
    }
    // 实时状态和重新识别仅绑定会话末尾。历史原文和协议顺序保持不变。
    val last = rows.lastOrNull() ?: return result
    val entry = result.lastOrNull() ?: return result
    if (last.id!=entry.id || last.role!="assistant" || last.kind!="message") return result
    val item = runCatching { JSONObject(last.payload ?: return result) }.getOrNull() ?: return result
    val status = item.optString("delivery")
    val source = item.optLong("sourceTurn")
    val retry = if (item.optBoolean("retryWrite")) rows.singleOrNull {
        it.turnId==last.turnId && it.role=="user" && it.kind=="message"
    }?.content else null
    if (status.isNotBlank() || retry!=null) result[result.lastIndex] = entry.copy(blocks=entry.blocks.map {
        if (it !is ChatBlock.Text) it else it.copy(retryInput=retry,
            retryTurnId=last.turnId?.takeIf { item.optInt("draftProtocol")==CURRENT_PROTOCOL },
            reminder=if (status.isNotBlank() && source>0 && it.link?.kind=="TODO")
                ReminderReceipt(last.conversationId,source,status) else null)
    })
    return result
}
