package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.TurnRepository
import org.json.*

/** 非 ASCII 按 UTF-16 单元，ASCII 按约三字符一个 token 保守估计。 */
internal fun estimate(text: String): Int {
    val ascii = text.count { it.code < 128 }
    return text.length - ascii + (ascii+2)/3
}

internal class ContextBudget(private val repo: TurnRepository,private val turn: SessionTurn,tools: JSONArray) {
    private val window = org.json.JSONObject(turn.params ?: "{}").optInt("max",65536).coerceAtLeast(1024)
    private val limit = minOf(window/10*6,if (window>32768) window-16384 else window) - estimate(tools.toString()) - 512

    suspend fun rows(): List<SessionMessage> {
        val cid = turn.conversationId
        if (turn.captureId != null) return repo.context(cid, turn.id)
        val (active, lastSeq) = repo.contextSnapshot(turn)
        val history = active.filter { it.kind != "summary" }
        val prior = active.lastOrNull { it.kind == "summary" }
        // 已结束回合的隐藏提案、工具行和核实明细不会发送，不能因它们提前丢掉追问指代。
        fun projected(row: SessionMessage): Int = when {
            !ModelContextBuilder.included(row,turn.id) -> 0
            row.turnId!=turn.id && row.kind=="message" -> estimate(row.content.orEmpty())+28
            else -> estimate(row.payload.orEmpty())
        }
        if (active.sumOf(::projected) <= limit) return listOfNotNull(prior)+history
        var keep = minOf(20000,limit/2)
        // 多草稿会让同一回合的消息在时间线上交错。压缩连续前缀，不能按回合重新排序。
        val boundary = history.indexOfFirst { it.turnId==turn.id }.takeIf { it>=0 } ?: history.size
        val candidates = history.take(boundary).filterNot { it.isCompacted }
        val drop = candidates.dropLastWhile { row ->
            keep -= projected(row)
            keep >= 0
        }
        if (drop.isEmpty()) return listOfNotNull(prior)+history
        val summary = summarize(prior?.content.orEmpty(),drop)
        repo.summarize(cid,drop.last().seq,lastSeq,summary)
        return repo.contextSnapshot(turn).first.sortedBy { it.kind != "summary" }
    }

    private fun summarize(prior: String, rows: List<SessionMessage>): String {
        val users = rows.filter { it.role == "user" }.mapNotNull { it.content }
        // 历史回答、数字及旧查询凭据只留作回看，归纳后不能升级为业务事实。
        val old = prior.lineSequence().firstOrNull { it.startsWith("当前目标：") }?.substringAfter("：")
        return listOf("当前目标："+users.lastOrNull().orEmpty().take(60),
            "此前请求："+(old ?: users.firstOrNull().orEmpty()).take(80),
            "仅供理解指代。查询结果与写入状态均须重新核实，不重做历史请求。").joinToString("\n")
    }

    /** 不拆开 assistant 调用及其结果。超长工具结果只传可复查的摘要。 */
    fun request(history: JSONArray): JSONArray? {
        if (estimate(history.toString()) <= limit) return history
        val out = JSONArray()
        for (i in 0 until history.length()) {
            val row = history.getJSONObject(i)
            if (row.optString("role") == "tool") {
                val data = JSONObject(row.getString("content"))
                data.put("coverage","truncated")
                data.remove("items")
                data.remove("refs")
                data.remove("chart_spec")
                out.put(JSONObject(row.toString()).put("content",data.put("truncated",true).toString()))
            } else out.put(row)
        }
        if (estimate(out.toString())<=limit) return out
        // 历史只含语义行。必须同时保留最新快照、当前原话和其后的完整调用结果。
        val firstRequired = (0 until out.length()).firstOrNull { i ->
            val m=out.getJSONObject(i)
            val content=m.optString("content")
            m.has("tool_calls") || content.startsWith("【当前待确认内容") ||
                (m.optString("role")=="user" && !content.startsWith("【历史") && !content.startsWith("【补充原话"))
        } ?: return null
        val kept = JSONArray()
        for (i in firstRequired until out.length()) kept.put(out.get(i))
        return kept.takeIf { estimate(it.toString()) <= limit }
    }
}
