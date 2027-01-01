package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.QuestionResponse
import org.json.JSONArray
import org.json.JSONObject

/** 复核端只报告差错类别，不能用返回值注入参数、展示文案或授予执行权限。 */
internal enum class TaskIssue(val code: String, val hint: String) {
    Regroup("regroup","上一版把同一件事拆成了多项。请把附属提醒放回所属待办的 reminderPlan，保留原事项的条件，合并重复项。"),
    Start("start","核实最早可执行的开始日期和时刻，保留用户给定的开始条件。"),
    Deadline("deadline","核实用户是否指定截止。误把最早可执行时刻当成截止时，应设开始并删除原有错误截止日期和时刻。"),
    Reminder("reminder","按问题和答复确定提醒日期和时刻。新建待办只给提醒时刻且无起止时，该时刻应写入截止日期和时刻；已有起止的待办用 reminderPlan 的 fixed 和 at 设独立提醒，保留原起止，不用备注或默认开关代替。"),
    Date("date","相对日期从原始发言日计算，回答问题时继承事项日期，明确改期才用新日期。"),
    Retained("retained","对照原始条件与用户手改值，补回遗漏条件，不沿用已经否定的值。"),
}

internal const val TASK_UNIT = "按独立事项建待办。同一件事的开始、截止、提醒属于同一项，独立时刻提醒放在该项 reminderPlan 中，不能另建一条提醒待办。"
internal const val TIME_BOUNDARY = "最早可执行的下限按原时刻填开始，表示从该刻起可以做，不要求准时执行，不加偏移，不据此设截止。"

internal const val TASK_AUDIT = """taskProjection 是本次拟提交到确认卡的待办字段。conversation 的 history 是依时间排列的用户原话与助手提问，接下来的 user 是当前输入，otherHistory 中的助手建议没有授权。先按用户原话还原事项、日期、可执行区间和提醒。用户重提时从最初描述中核实对象和操作时间。跳过的是问题，不能据此抹掉用户再次要求的事项。简答只补所问条件，沿 subject、basisMessageIds 回溯原始要求。逐一对照 after，事项被替换或变成泛称、遗漏此前的开始限制也要退回。before 是可能有错的旧预览，模型的解释和历史猜测都不能作为用户要求。
农历重复须保留 lunar_calendar 生成的 L1 规则，其中时刻为逐次截止，不另设固定提醒。若用公历年重复替代农历，返回 date 修订。
$TASK_UNIT 先核对操作数量。多个新增待办中，若将同一事项的提醒单独建成另一项，返回 {"result":"regroup"}。用户明确要求多件独立事项时禁止合并。
只在确有冲突时返回 {"result":"revise","issue":"deadline"}，issue 只可为 start（开始条件错漏）、deadline（错误截止）、reminder（提醒缺失、时刻或类型错误）、date（日期不符）、retained（其他已明确条件丢失）。不要生成修改值。
$TIME_BOUNDARY 若 after 已按下限设置开始且未加截止，应认可该时间条件。纠正错误时间需检查 after 是否仍留有无依据的截止日期或时刻。按历史语境理解简短时间答复；已有起止时独立提醒不改起止，不用备注或截止代替；新建待办只给提醒时刻且无起止时，该时刻应作为截止日期和时刻。无提醒要求时无需额外设置。不因措辞差异或未指定可选字段而要求修订。"""

/**
 * 待办复核只用本次可见证据。将原话和当时的消息编号、时区放在一起，
 * 旧回复与旧操作分列，避免把助手曾提议的值当成用户要求。原生工具协议保持只读。
 */
internal fun JSONArray.taskEvidence(): JSONArray {
    val context = JSONObject(getJSONObject(0).getString("content"))
    val history = context.getJSONArray("history")
    val users = JSONArray()
    val other = JSONArray()
    repeat(history.length()) { i ->
        val row = history.getJSONObject(i)
        when {
            row.optString("role")=="user" -> users.put(row)
            row.has("question") -> users.put(row.only("role","seq","messageId","question"))
            else -> other.put(row)
        }
    }
    val facts = JSONObject().put("history",users)
    val current = context.remove("currentInputs") as JSONArray
    context.remove("history")
    for (name in context.keys()) facts.put(name,context.get(name))
    facts.put("otherHistory",other)
    val out = JSONArray().put(JSONObject().put("role","context").put("content",facts))
    repeat(current.length()) { i ->
        val raw = getJSONObject(i+1)
        check(raw.getString("role")=="user")
        out.put(current.getJSONObject(i).put("content",raw.getString("content")))
    }
    for (i in current.length()+1 until length()) out.put(getJSONObject(i))
    return out
}

/** 修订单次受限。修改只允许落到原来的卡、版本和同一组项目，不能顺带改变已选问题。 */
internal data class TaskRetry(
    val tool: String, private val count: Int, private val targets: Set<List<Long>>,
    private val replies: Set<QuestionResponse>, private val regroup: Boolean = false,
) {
    // 只有明确否决了拆分的复核才能减少同批新增数。不可增加项目或变更问题。
    fun limitedBy(issue: TaskIssue): TaskRetry? = when {
        issue!=TaskIssue.Regroup -> this
        tool=="propose_task" && count>1 -> copy(regroup=true)
        else -> null
    }

    fun accepts(next: TaskRetry?): Boolean =
        if (!regroup) this==next else next!=null && next.count in 1 until count &&
            copy(count=next.count,regroup=false)==next

    /** 只保留已解析的标识，不带回上一版未通过的猜测和自由文字。 */
    fun instruction(issue: TaskIssue): String {
        val scope = JSONObject().put("tool",tool)
        if (regroup) scope.put("maxCalls",count-1) else scope.put("calls",count)
        if (targets.isNotEmpty()) scope.put("targets",JSONArray(targets.map { (card,revision,item) ->
            JSONObject().put("interactionId",card).put("revision",revision).put("proposalId",item)
        }))
        replies.singleOrNull()?.let { scope.put("responseTo",it.json()) }
        return "上一版未采用。"+issue.hint+
            "从用户原话重新构造完整调用，范围固定为 $scope 。日期和时刻分别填写。"+
            if (tool=="update_proposal") "同一项目只出现一次。清空用同项 clearSourceMessageId 指向本轮纠正消息。" else ""
    }

    companion object {
        fun of(response: Completion.Success, projection: JSONArray?, request: JSONArray): TaskRetry? {
            if (projection == null || projection.length()==0) return null
            val calls = response.calls
            val tool = calls.firstOrNull()?.name ?: return null
            if (tool=="propose_task") {
                if (calls.size!=projection.length() || calls.any { it.name!=tool }) return null
            } else if (tool!="update_proposal" || calls.size!=1) return null
            return runCatching {
                // 非待办不会进入时间投影。不能让重试借此增加、替换其他业务操作。
                if (tool=="update_proposal") {
                    val args = calls.single().objectArgs()
                    val count = if (args.has("changes")) args.getJSONArray("changes").length() else 1
                    require(count==projection.length())
                }
                val targets = if (tool=="update_proposal") List(projection.length()) { i ->
                    val row=projection.getJSONObject(i)
                    listOf(row.getLong("interactionId"),row.getLong("revision"),row.getLong("proposalId"))
                }.toSet() else emptySet()
                val inputs = JSONObject(request.getJSONObject(0).getString("content")).getJSONArray("currentInputs")
                val only = if (inputs.length()==1) inputs.getJSONObject(0).getLong("messageId") else null
                val links=calls.mapNotNull { call ->
                    val args=call.objectArgs()
                    if (!args.has("responseTo")) return@mapNotNull null
                    val link = QuestionResponse.read(args.getJSONObject("responseTo"))
                    link.copy(sourceMessageId=link.sourceMessageId ?: requireNotNull(only))
                }.toSet()
                require(links.size<=1)
                TaskRetry(tool,calls.size,targets,links)
            }.getOrNull()
        }
    }
}
