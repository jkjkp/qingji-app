package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.containsInternalReceipt

import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.data.conversation.session.SessionMessage
import org.json.JSONArray
import org.json.JSONObject

/**
 * 旧协议的上下文入口，V3 仅复用协议字段清理。界面上的「用户确认」「执行回执」不进入模型上下文：
 * 用户决定已经由对应工具结果表达，再插一条用户消息会夹在 assistant(tool_calls) 与 tool 结果之间，
 * 破坏 Chat Completions 的协议顺序。历史结构化回答只投影纯文本结论，不传卡片/目录原始 JSON。
 */
internal object ModelContextBuilder {
    private val protocol = setOf("role", "content", "tool_calls", "tool_call_id", "name")
    private val excluded = setOf("interaction_response", "execution_result", "action_response")

    /** 当前回合的协议行（不含 display），加上此前所有普通消息、摘要、历史展示快照与撤销同步记录；交互回复不参与。 */
    fun included(row: SessionMessage, turnId: Long): Boolean {
        if (row.kind in excluded) return false
        if (row.payload.isNullOrBlank()) return false
        if (row.kind == "draft_receipt" || row.kind=="draft_context") return true
        if (row.kind == StructuredSnapshots.KIND || row.kind == "undo_note") return row.turnId != turnId
        return row.turnId == turnId || row.kind in listOf("message", "summary")
    }

    fun build(rows: List<SessionMessage>, turnId: Long): JSONArray {
        val history = JSONArray()
        // 已关闭的问卡不会把上一轮工具调用带过来。仅投影被本次输入引用的问句，保留指代。
        val replyTo = rows.lastOrNull { it.turnId == turnId && it.role == "user" && it.kind == "message" }?.replyToMessageId
        rows.forEach { row ->
            if (row.id == replyTo && row.kind == "tool_call" && row.turnId != turnId) {
                val question = runCatching {
                    val fn = JSONObject(requireNotNull(row.payload)).getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function")
                    if (fn.getString("name") == "ask_user") JSONObject(fn.getString("arguments")).getString("question") else null
                }.getOrNull()
                if (question != null) history.put(JSONObject().put("role", "assistant").put("content", question))
            }
            if (!included(row, turnId)) return@forEach
            if (row.kind=="draft_receipt") {
                val body = runCatching { JSONObject(row.payload.orEmpty()).optString("content") }.getOrDefault("")
                val statuses = runCatching { JSONArray(body.substringAfter("【本机执行结果】")) }.getOrNull()
                val state = if (statuses?.length()==1) when (statuses.optJSONObject(0)?.optString("status")) {
                    "done" -> "已执行"
                    "cancelled" -> "已取消"
                    else -> "需核实"
                } else "需逐项核实"
                history.put(assistant("本机执行结果（历史）：$state。当前状态需重新核实。"))
                return@forEach
            }
            if (row.role=="assistant" && row.content?.containsInternalReceipt()==true) return@forEach
            if (row.kind == StructuredSnapshots.KIND) {
                val text = StructuredSnapshots.plainText(row.payload) ?: return@forEach
                history.put(JSONObject().put("role", "assistant").put("content", "【历史回复】$text"))
                return@forEach
            }
            val message = runCatching { JSONObject(requireNotNull(row.payload)) }.getOrNull() ?: return@forEach
            if (message.optString("role").isEmpty()) return@forEach
            // 工具回执不发给下一轮。标出历史请求，避免连续 user 被当成待办队列。
            if (row.turnId != turnId && row.role == "user" && row.kind == "message") {
                message.put("content", "【历史请求，仅用于理解上下文】" + message.optString("content"))
            }
            if (row.turnId!=turnId && row.role=="assistant" && row.kind=="message") {
                message.put("content","【历史回复】"+message.optString("content"))
            }
            if (row.kind=="summary") {
                val goals = message.optString("content").lines().filter { it.startsWith("当前目标：") || it.startsWith("此前请求：") }
                message.put("content","【历史请求，仅用于理解上下文】"+goals.joinToString("\n"))
            }
            history.put(sanitize(message))
        }
        return history
    }

    /** 只保留协议字段，界面附加的字段不能泄漏到请求体里。 */
    fun sanitize(message: JSONObject): JSONObject = JSONObject().apply {
        message.keys().asSequence().filter { it in protocol }.forEach { put(it, message.get(it)) }
    }
}
