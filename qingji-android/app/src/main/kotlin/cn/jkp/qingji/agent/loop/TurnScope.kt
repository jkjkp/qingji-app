package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.hasQuestionProtocol
import org.json.JSONArray
import org.json.JSONObject

/** 只收窄明确独立的待办。含指代、账务或追加请求的文本仍允许跨领域查询。 */
internal class TurnScope private constructor(val standaloneTask: Boolean, private val editTime: Boolean, private val redirect: Boolean,
    val reviewOnly: Boolean, private val readOnly: Boolean, private val createOnly: Boolean) {
    fun allows(tool: String) = if (reviewOnly) tool in setOf("query_ledger","ask_user","render_message")
    else if (readOnly) !tool.startsWith("propose_") && tool!="complete_task"
    else if (createOnly && tool in setOf("complete_task","propose_edit","propose_delete")) false
    else when (tool) {
        "query_ledger", "query_overview", "query_ideas" -> !standaloneTask
        "propose_entry", "propose_idea" -> !redirect
        "propose_task" -> !editTime
        else -> true
    }

    fun rejection(tool: String) = when (tool) {
        "propose_entry", "propose_idea" -> "用户已改为添加待办，请仅提议待办"
        "query_ledger" -> "本轮只处理待办，无需查询账目"
        "query_overview", "query_ideas" -> "本轮只处理待办，无需查询其他类别记录"
        else -> "请先查询已有待办并修改时间，找不到时先询问用户"
    }

    fun definitions(all: JSONArray): JSONArray {
        if (!standaloneTask && !reviewOnly && !readOnly && !createOnly) return all
        return JSONArray().apply {
            for (i in 0 until all.length()) {
                val definition = all.getJSONObject(i)
                if (allows(definition.getJSONObject("function").getString("name"))) put(definition)
            }
        }
    }

    companion object {
        private val readRequest = Regex("查询|查一下|帮我查|统计|核实|核对|有几[条项笔个]|有哪些|多少[钱笔项条]|列出|复盘|是否存在|有没有")
        private val changeRequest = Regex("改|记一|记下|记账|删|创建|加|提醒我|设为|设置|保存|打卡|标记|补齐|补全|新增|完成.*待办|撤销|推迟")
        private val task = Regex("提醒我|(?:添加|新增|创建|新建|加个|加一条).{0,8}待办|^待办[：:]|remind me|add a task", RegexOption.IGNORE_CASE)
        private val timeChange = Regex("的时间(?:定在|改到|改成|改为|调到|调整到)|的提醒时间(?:改|调)")
        private val related = Regex(
            "账|帐|花费|花了|花多少|支出|消费|收入|开销|开支|收支|结余|金额|预算|余额|付款|还款|退款|多少钱|统计|明细|报销|费用|人民币|元|块钱|[¥￥$]|" +
                "刚才|之前|上面|前面|上次|这笔|那笔|这些|那些|这个|那个|它|上述|查询|查一下|一起|以及|还要|再帮|再看|对比|比较|那一笔|这一笔|刚刚|前一笔|根据|顺便|另外|同时|再查|并查|帮我查|看看|[?？]|" +
                "spend|spent|expense|income|budget|ledger|those|that|also|and check|how much",
            RegexOption.IGNORE_CASE,
        )

        private val toTask = Regex("""(?:请|帮我)?(?:把它|这个|这件事)?(?:放到|放进|加入|加到|转为|改成|改为|添加到|添加)?待办(?:里|里面|事项|清单)?[吧。！!]?""")

        fun from(text: String, previous: List<String> = emptyList(), answer: String? = null): TurnScope {
            val redirect = toTask.matches(text) || (answer != null && toTask.matches(answer))
            val change = timeChange.find(text)
            val intent = TurnIntent.of(text)
            val single = (intent.errand || task.containsMatchIn(text) || change != null) && !related.containsMatchIn(text)
            val title = change?.let { text.substring(0, it.range.first).trim().removePrefix("把") }
            val known = !title.isNullOrBlank() && previous.any { it.contains(title) }
            return TurnScope(single || redirect, single && known && !task.containsMatchIn(text), redirect, titleInquiry(text),
                intent.purpose in setOf(Purpose.SUGGEST,Purpose.QUESTION,Purpose.VERIFY) ||
                    (!redirect && intent.purpose==Purpose.QUERY && !Regex("并|然后|再帮|同时|顺便").containsMatchIn(text)) ||
                    (!redirect && !single && readRequest.containsMatchIn(text) && !changeRequest.containsMatchIn(text)),
                intent.purpose==Purpose.CREATE && !Regex("改|删除|撤销|标记").containsMatchIn(text))
        }
    }
}

/** 已持久化的错误混合批次仅在阅读时隐藏对应查询回执。按回合与调用 ID 配对，保留其他结果。 */
internal fun unrelatedReceipts(rows: List<SessionMessage>): Set<Long> {
    val hidden = mutableSetOf<Long>()
    for (turn in rows.filter { it.turnId != null }.groupBy { it.turnId }.values) {
        if (turn.any { it.hasQuestionProtocol() }) continue
        val input = turn.firstOrNull { it.role == "user" && it.kind == "message" } ?: continue
        if (!TurnScope.from(input.content.orEmpty()).standaloneTask) continue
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
