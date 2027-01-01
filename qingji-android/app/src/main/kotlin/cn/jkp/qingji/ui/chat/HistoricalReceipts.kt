package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.data.conversation.hasQuestionProtocol
import cn.jkp.qingji.data.conversation.session.SessionMessage
import org.json.JSONObject

private val task = Regex("提醒我|待办|的时间(?:定在|改到|改成|改为|调到|调整到)|的提醒时间(?:改|调)|去.{0,24}(?:取|拿|领|办|带|交|买|还|送|接)|remind me|add a task", RegexOption.IGNORE_CASE)
private val related = Regex(
            "账|帐|花费|花了|花多少|支出|消费|收入|开销|开支|收支|结余|金额|预算|余额|付款|还款|退款|多少钱|统计|明细|报销|费用|人民币|元|块钱|[¥￥$]|" +
                "刚才|之前|上面|前面|上次|这笔|那笔|这些|那些|这个|那个|它|上述|查询|查一下|一起|以及|还要|再帮|再看|对比|比较|那一笔|这一笔|刚刚|前一笔|根据|顺便|另外|同时|再查|并查|帮我查|看看|[?？]|" +
                "spend|spent|expense|income|budget|ledger|those|that|also|and check|how much",
            RegexOption.IGNORE_CASE)

/** 已持久化的错误混合批次仅在阅读时隐藏对应查询回执。按回合与调用 ID 配对，保留其他结果。 */
internal fun unrelatedReceipts(rows: List<SessionMessage>): Set<Long> {
    val hidden = mutableSetOf<Long>()
    for (turn in rows.filter { it.turnId != null }.groupBy { it.turnId }.values) {
        if (turn.any { it.hasQuestionProtocol() }) continue
        val input = turn.firstOrNull { it.role == "user" && it.kind == "message" } ?: continue
        // 历史回执没有业务编号，只能按原有的任务标记过滤误附的账目。当前消息不经过这里。
        val text = input.content.orEmpty().trim()
        if (related.containsMatchIn(text) || !task.containsMatchIn(text)) continue
        val rejected = mutableSetOf<String>()
        for (row in turn) {
            if (row.role == "assistant" && row.kind == "tool_call") {
                val calls = runCatching { JSONObject(row.payload.orEmpty()).optJSONArray("tool_calls") }.getOrNull() ?: continue
                for (i in 0 until calls.length()) {
                    val call = calls.optJSONObject(i) ?: continue
                    val id = call.optString("id").takeIf { it.isNotBlank() } ?: continue
                    if (call.optJSONObject("function")?.optString("name") == "query_ledger") rejected.add(id)
                    else rejected.remove(id)
                }
            } else if (row.role == "tool" && rejected.remove(row.toolCallId)) hidden.add(row.id)
        }
    }
    return hidden
}
