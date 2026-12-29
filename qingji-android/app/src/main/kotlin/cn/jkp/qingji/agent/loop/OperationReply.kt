package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionProposal
import org.json.JSONObject
import cn.jkp.qingji.domain.interaction.taskReminders
import cn.jkp.qingji.domain.interaction.reviewText

private val historyTag = Regex("""【历史(?:回复|请求)[^】]*】""")
private val claim = Regex(
    """(?:已(?:经)?|成功|刚刚|刚才|帮你|为你|给你|现在就|这就|马上).{0,32}(?:设为|设置|设成|设好|保存|添加|加到|新建|创建|修改|改为|改成|记账|记下|记了|记一笔|记入|写入|删除|开启|打开|关闭|更新|撤销|安排|提交|完成了)|""" +
        """(?:设|保存|加|建|改|记|删|更新|打开|安排|写入|撤销|完成)(?:好了?|成功|完毕|上了)|到时.{0,6}提醒|会提醒你|搞定|已办妥|已处理|已记一笔|已记好|已加上|已设在|提醒已开|提醒已关|安排妥当|(?:saved|updated|scheduled|created|deleted)\b""",
    RegexOption.IGNORE_CASE,
)
internal val writeIntent = Regex("""^(?:请|帮我|给我|麻烦|把)*(?:设置|设为|新增|添加|记一笔|记下|记个|改成|改为|删除|修改|创建|提醒我|新建|保存|完成待办)|(?:帮我|请你).{0,8}(?:提醒|记账|保存|添加)|\d+点.*提醒""")
internal val compound = Regex("顺便|同时|再查|再看|再帮|并查|然后|以及|另外|统计|多少|查询|列出|看看|对比|分析|还要")

internal fun assistant(text: String) = JSONObject().put("role","assistant").put("content",text)

internal fun describeRecord(kind: String?, saved: JSONObject): String = when (kind) {
    "task" -> buildList {
        add("「${saved.optString("title")}」")
        for ((key,name) in listOf("start" to "开始","due" to "截止")) {
            val date = saved.optString(key+"Date")
            val time = saved.optString(key+"Time")
            if (date.isNotEmpty()) add("$name " + listOf(date,time).filter { it.isNotEmpty() }.joinToString(" ") +
                if (saved.has("reminderPlan")) "" else if (saved.optBoolean(key+"Reminder")) "（提醒已开）" else "（提醒未开）")
        }
        if (saved.optString("repeatRule").isNotEmpty()) add(if (saved.optBoolean("dueReminder")) "重复提醒已开" else "重复待办")
        if (saved.has("reminderPlan")) add("提醒设置为" + saved.taskReminders().reviewText())
        if (size == 1) add("未安排日期，未开启提醒")
        if (saved.has("completed")) add("已完成")
    }.joinToString("，")
    "entry" -> listOf(saved.optString("title"), saved.optString("category"), if (saved.optBoolean("refund")) "退款" else
        if (saved.optString("type")=="income") "收入" else "支出", saved.optString("amount")+" 元", saved.optString("note"))
        .filter { it.isNotBlank() }.let { parts ->
            if (saved.optString("title").isNotBlank() && saved.optString("title")==saved.optString("note"))
                parts.dropLast(1) else parts
        }.joinToString(" ")
    "idea" -> listOf(saved.optString("title"), saved.optString("content"))
        .filter { it.isNotBlank() }.joinToString(" ").take(100)
    else -> saved.optString("name")
}

internal fun JSONObject.link(row: SessionProposal) = apply {
    put("sourceTurn", row.turnId)
    if (row.tool!="propose_delete" && row.targetType in setOf("task","entry","idea")) {
        put("recordType",row.targetType)
        put("recordLink",row.targetId)
    }
}

internal fun SessionProposal.hasReminder(): Boolean {
    if (status!="done" || targetType!="task" || tool=="propose_delete") return false
    val saved = JSONObject(payload).optJSONObject("saved") ?: return false
    return saved.taskReminders().items.isNotEmpty()
}

internal typealias DeliveryCheck = suspend (Long, JSONObject) -> String

internal suspend fun receipt(rows: List<SessionProposal>, delivery: DeliveryCheck): JSONObject {
    var feedback = ""
    val text = rows.map { row ->
        val payload = JSONObject(row.payload)
        val saved = payload.optJSONObject("saved")
        val kind = when (row.targetType) {
            "task" -> "待办"
            "entry" -> "账目"
            "idea" -> "想法"
            "category" -> "类别"
            else -> "标签"
        }
        when {
            row.status=="undone" -> "已撤销这次操作。"
            row.status=="placed" -> "仍待确认，尚未保存。"
            row.status!="done" -> "未执行这项操作。"
            row.tool=="propose_delete" || payload.optString("action")=="delete" -> "${kind}已删除。"
            saved==null -> "操作已完成，请查看记录。"
            else -> {
                val action = when (row.tool) {
                    "propose_edit" -> "已修改"
                    "complete_task" -> if (payload.getJSONObject("after").optBoolean("undone")) "已恢复" else "已打卡"
                    else -> "已保存"
                }
                val status = if (row.targetType=="task" && row.targetId!=null &&
                    (saved.taskReminders().items.isNotEmpty())) delivery(row.targetId,saved) else ""
                if (rows.size==1) feedback = status
                if (row.targetType=="entry" && row.tool=="propose_edit") {
                    val old = payload.optJSONObject("before")
                    val changed = listOf("title" to "标题","note" to "备注","amount" to "金额","category" to "类别",
                        "timestamp" to "时间","type" to "收支","refund" to "退款").filter { (key,_) ->
                        old?.optString(key)!=saved.optString(key)
                    }
                    when {
                        old==null || changed.isEmpty() -> "账目已保存。"
                        changed.singleOrNull()?.first=="title" -> saved.optString("title").takeIf { it.isNotBlank() }
                            ?.let { "标题已改为「$it」。" } ?: "标题已清空。"
                        else -> "已修改账目${changed.joinToString("、") { it.second }}。"
                    }
                } else "$kind$action，${describeRecord(row.targetType,saved)}。$status"
            }
        }
    }
    return assistant(text.joinToString("\n")).apply {
        rows.singleOrNull()?.takeIf { it.status=="done" }?.let { link(it) }
        if (feedback.isNotBlank()) put("delivery",feedback)
    }
}

internal suspend fun checkedAnswer(input: String, answer: String, rows: List<SessionProposal>, attempted: Boolean,
    delivery: DeliveryCheck, evidence: ReadEvidence, structured: Boolean=false): JSONObject? {
    val clean = answer.replace(historyTag,"").trim()
    val suspicious = claim.containsMatchIn(clean.replace(Regex("""[\s*_\x60]+"""),""))
    if (rows.isNotEmpty()) {
        if (compound.containsMatchIn(input) && rows.none { it.hasReminder() } && !suspicious && clean.isNotBlank() && clean==answer.trim()) return evidence.check(input,clean,structured)
        return receipt(rows,delivery)
    }
    if (suspicious || attempted || (writeIntent.containsMatchIn(input) && !compound.containsMatchIn(input) &&
            !clean.endsWith("？") && !clean.endsWith("?") && !clean.startsWith("{"))) {
        return assistant("这次没有保存任何更改。请说明要调整的记录和内容。")
    }
    evidence.check(input,clean,structured)?.let { return it }
    return if (historyTag.containsMatchIn(answer)) assistant(clean.ifBlank { "请再说一下具体需求。" }) else null
}
