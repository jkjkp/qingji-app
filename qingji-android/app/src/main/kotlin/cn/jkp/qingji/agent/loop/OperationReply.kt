package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionProposal
import org.json.JSONObject
import cn.jkp.qingji.domain.interaction.taskReminders
import cn.jkp.qingji.domain.interaction.reviewText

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
        if (saved.optString("type")=="income") "收入" else "支出", saved.optString("amount")+" 元",
        cn.jkp.qingji.domain.ledger.ForeignMoney.from(saved)?.let { "（原价 ${it.originalText}）" }.orEmpty(),
        saved.optString("note"))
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
