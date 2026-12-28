package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionProposal
import org.json.JSONObject

/** 只用实际返回的业务身份与统计判断进展，忽略调用 ID、顺序、关键词和换页令牌的字符串差异。 */
internal class TurnProgress(initial: Collection<String>) {
    private val records = mutableSetOf<Pair<String,Long>>()
    private val summaries = mutableSetOf<List<String>>()
    private var lastFailed = false
    private var lastScope: String? = null
    private var matched: Long? = null
    private var complete = false
    init { advance(initial) }

    fun advance(raw: Collection<String>): Boolean {
        val before = records.size + summaries.size
        for (body in raw) {
            val result = runCatching { JSONObject(body) }.getOrNull() ?: continue
            lastFailed = result.has("error")
            if (lastFailed) continue
            val query = result.optJSONObject("query")
            if (query!=null) {
                lastScope = if (query.optString("scope")=="all") "全部历史"
                    else listOfNotNull(query.opt("start"),query.opt("end")).joinToString(" 至 ")
                matched = if (result.has("count")) result.optLong("count") else null
                complete = result.optString("coverage")=="complete"
            }
            val refs = result.optJSONArray("refs")
            if (refs!=null && refs.length()>0) {
                repeat(refs.length()) { i ->
                    val item = refs.getJSONObject(i)
                    records.add(item.optString("kind") to item.getLong("id"))
                }
            } else {
                val keys = listOf("count","expense_fen","income_fen","missing","completed_task_count",
                    "upcoming_task_count","idea_count","status","id","category_count","tag_count")
                summaries.add(keys.filter(result::has).map { it+result.optString(it) })
            }
        }
        return records.size+summaries.size > before
    }

    // 只保存用户可见的业务进度。重启仍从原始工具行重建去重集合，不能凭摘要授权。
    fun signature(stale: Int,timed: Boolean,ops: List<SessionProposal>): String {
        val data=JSONObject().put("reason",when {
            timed -> "time"
            lastFailed -> "tool"
            else -> "stalled"
        }).put("read",records.size).put("saved",ops.count { it.status=="done" })
        data.put("scope",lastScope).put("matched",matched).put("complete",complete)
        return "$stale:$data"
    }

    fun pause(timed: Boolean, ops: List<SessionProposal>): String {
        val reason = when {
            timed -> "处理时间较长，已暂停。"
            lastFailed -> "查询未成功，已暂停。"
            else -> "没有找到更多结果，已暂停。"
        }
        val read = if (records.isEmpty()) "" else "已读取 ${records.size} 条不同记录。"
        val saved = ops.count { it.status=="done" }
        return reason + read + if (saved==0) "尚未修改记录。" else "已保存 $saved 项。"
    }
}
