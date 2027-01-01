package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.Tool
import cn.jkp.qingji.agent.tools.ToolRegistry
import org.json.JSONArray
import org.json.JSONObject

internal const val SEARCH_HISTORY = "search_conversation"
internal const val GET_HISTORY = "get_conversation_context"
private const val PAGE = 8

private fun integer() = JSONObject().put("type","integer").put("minimum",1)
private fun JSONObject.positive(key: String): Long {
    val n = get(key)
    require(n is Int || n is Long)
    return (n as Number).toLong().also { require(it > 0) }
}

internal fun historyTools(read: suspend ((ConversationMemory) -> JSONObject) -> JSONObject): ToolRegistry {
    fun tool(search: Boolean) = object : Tool {
        override val label = if (search) SEARCH_HISTORY else GET_HISTORY
        override val description = if (search)
            "按给定字面内容检索本会话原话、问题和历史提案（含取消）。用 nextBeforeSeq 继续。不查询业务库。"
        else "用 messageId 或 subject 查历史。原样传 nextFacts 续读操作，过期重查。正文用 offset，关联页用 beforeSeq。历史无执行权限。"
        val fields = JSONObject().put("beforeSeq",integer()).apply {
            if (search) {
                put("query",JSONObject().put("type","string").put("maxLength",128))
                put("limit",integer().put("maximum",PAGE))
            } else {
                put("messageId",integer()).put("subject",integer())
                put("offset",JSONObject().put("type","integer").put("minimum",0))
                put("factCursor",JSONObject().put("type","string").put("maxLength",64))
            }
        }
        override val schema = JSONObject().put("type","object").put("properties",fields)
            .put("additionalProperties",false).put("required",if (search) JSONArray().put("query") else JSONArray())

        override fun validate(args: JSONObject) {
            require(args.keys().asSequence().all { fields.has(it) })
            if (args.has("beforeSeq")) args.positive("beforeSeq")
            if (search) {
                val text = args.get("query")
                require(text is String && text.isNotBlank() && text.length <= 128)
                if (args.has("limit")) require(args.positive("limit") <= PAGE)
            } else {
                require(args.has("messageId") xor args.has("subject"))
                args.positive(if (args.has("subject")) "subject" else "messageId")
                if (args.has("offset")) {
                    val offset = args.get("offset")
                    require(args.has("messageId") && !args.has("beforeSeq") && offset is Int && offset >= 0)
                }
                if (args.has("factCursor")) {
                    val cursor = args.opt("factCursor")
                    require(args.has("messageId") && args.length()==2 && cursor is String && cursor.length in 1..64)
                }
            }
        }
        override suspend fun execute(args: JSONObject) = read { archive ->
            val before = args.optLong("beforeSeq",Long.MAX_VALUE)
            if (search) archive.search(args.getString("query").trim(),before,args.optInt("limit",5))
            else archive.lookup(args.optLong("messageId",args.optLong("subject")),before,args.optInt("offset"),
                args.opt("factCursor") as? String)
        }
    }
    return ToolRegistry(listOf(tool(true),tool(false)))
}

private fun page(rows: List<JSONObject>, cursor: Long? = null) =
    JSONObject().put("scope","conversation_history").put("historical",true).put("items",JSONArray(rows))
        .put("coverage",if (cursor == null && rows.none { it.has("nextOffset") || it.has("nextFacts") }) "complete" else "page")
        .put("nextBeforeSeq",cursor)

private fun ConversationMemory.search(query: String,before: Long,limit: Int): JSONObject {
    val found = mutableListOf<JSONObject>()
    var checked = 0
    for (row in preceding(before)) {
        val entry = historical(row)
        if (entry != null) {
            val parts = listOf(entry.optString("text")) + factsAt(row.id).map { fact ->
                // 只搜索可见内容。协议键、内部状态和数字 ID 不产生命中。
                val fields = fact.optJSONObject("fields")
                if (fields == null) fact.optString("question")
                else fields.keys().asSequence().map { fields.optString(it) }.joinToString(" ")
            }
            for (part in parts) {
                val at = part.indexOf(query,ignoreCase=true)
                if (at == -1) continue
                val start = part.safeBoundary((at-48).coerceAtLeast(0))
                val end = part.safeBoundary(minOf(part.length,at+query.length+72))
                found += stamp(row).put("excerpt",part.substring(start,end))
                break
            }
        }
        // 有限扫描，空页也可能还有更早消息。严禁将本工具当作全库查无记录的凭据。
        if (found.size == limit || ++checked >= 256) return page(found,row.seq)
    }
    return page(found)
}

internal fun String.safeBoundary(at: Int) =
    if (at > 0 && at < length && this[at].isLowSurrogate()) at-1 else at

private fun ConversationMemory.lookup(id: Long, before: Long, offset: Int, factCursor: String?): JSONObject {
    val source = previous(id)
    fun missing() = JSONObject().put("scope","conversation_history").put("historical",true).apply {
        if (factCursor==null) put("error","history_unavailable").put("code","history_unavailable")
        else put("error","历史内容已变化或游标无效，请从该消息重新读取。")
            .put("code","stale_history").put("coverage","stale")
    }
    if (source == null) return missing()
    val limit = historyPageLimit()
    val found = mutableListOf<JSONObject>()
    if (before == Long.MAX_VALUE) {
        val first = historyEntry(bodies(listOf(source)).single(),offset,factCursor) ?: return missing()
        found.add(first)
        if (offset > 0 || factCursor!=null) return page(found)
    }
    val linked = relatedTo(id).asSequence().filter { it != id }.mapNotNull(::previous)
        .filter { it.seq < before }.sortedByDescending { it.seq }
    for (row in linked) {
        val record = historyEntry(bodies(listOf(row)).single()) ?: continue
        if (found.size >= PAGE || page(found + record,row.seq+1).toString().length > limit) {
            if (found.isEmpty()) return missing()
            return page(found.sortedBy { it.getLong("seq") },row.seq+1)
        }
        found.add(record)
    }
    return page(found.sortedBy { it.getLong("seq") })
}
