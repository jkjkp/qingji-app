package cn.jkp.qingji.domain.interaction

import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

private fun String.wholeObject(): JSONObject? = try {
    val reader = JSONTokener(this)
    (reader.nextValue() as? JSONObject)?.takeIf { reader.nextClean() == 0.toChar() }
} catch (_: JSONException) {
    null
}

// 只认查账工具的整包结构，单独出现的金额字段也可能是用户要求的 JSON 示例。
private fun JSONObject.isLedgerResult() =
    optJSONArray("items") != null && optJSONArray("refs") != null && optJSONObject("query") != null &&
        has("coverage") && (has("expense_fen") && has("income_fen") && has("net_fen") ||
            opt("audit") == "title" && has("checked") && has("missing"))

// 会话记录、请求上下文和展示参数都不能充当普通回复。显式代码示例另行处理。
private fun JSONObject.isConversationData() =
    opt("kind") == "message" && has("text") ||
        opt("kind") == "conversation_context" ||
        opt("role") == "assistant" && has("content") ||
        has("version") && optJSONArray("blocks") != null || isLedgerResult()

/** 只检查模型输出的协议结构。泄漏的参数不能转成调用，也不能作为回答保存。 */
internal fun String.exposesProtocol(): Boolean {
    if (containsInternalReceipt()) return true
    val raw = trim()
    if (raw.isEmpty()) return false
    val body = if (raw.endsWith("```") && raw.substringBefore('\n') in setOf("```", "```json"))
        raw.substringAfter('\n').removeSuffix("```").trim() else raw
    if (body.startsWith("<｜｜DSML｜｜") || body.startsWith("</｜｜DSML｜｜")) return true
    if (!body.startsWith('{')) return false
    if ("</｜｜DSML｜｜" in body) return true
    val data = body.wholeObject() ?: return false
    if (body == raw && data.isConversationData()) return true
    return data.optJSONObject("fieldOrigins") != null || data.optJSONObject("responseTo") != null ||
        data.has("interactionId") && data.has("revision") &&
            (data.has("changes") || data.has("proposalId") || data.has("proposalIds") || data.has("status") || data.length()==2) ||
        data.optJSONArray("tool_calls") != null || data.has("name") && data.has("arguments") ||
        data.has("question") && (data.optJSONArray("options") != null || data.has("chooseFromInteractionId"))
}

/** 旧助手正文只还原确定的单层消息，不把内部文本再次解析为组件或动作。 */
internal fun String.historicalAssistantText(): String {
    if (containsInternalReceipt()) return UNVERIFIED_REPLY
    val raw = trim()
    if (!raw.startsWith('{')) return this
    val data = raw.wholeObject() ?: return this
    if (!data.isConversationData()) return this
    val text = data.opt("text") as? String
    if (data.opt("kind") == "message" && data.length() == 2 && !text.isNullOrBlank() &&
        !text.exposesProtocol() && LocalWidget.parseAny(text) == null) return text
    return "这条历史回复无法完整显示。"
}
