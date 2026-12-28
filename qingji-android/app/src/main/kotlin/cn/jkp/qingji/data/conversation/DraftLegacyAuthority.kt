package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.ledger.parseAmountFen
import org.json.JSONObject

/** 仅用于 V1/V2 在途回合，不参与 V3 的输入或授权。 */
internal suspend fun legacyAuthorization(
    row: SessionProposal, input: SessionMessage?, alwaysConfirm: suspend () -> Boolean,
): Boolean {
    if (row.tool=="complete_task") return true
    if (row.targetId!=null) return false
    val payload = JSONObject(row.payload)
    val after = payload.getJSONObject("after")
    val explicit = when (row.tool) {
        "propose_entry","propose_task","propose_idea" -> after.optBoolean("explicit")
        "propose_label" -> payload.optString("action")=="create" && payload.optBoolean("explicit")
        else -> false
    }
    return explicit && !alwaysConfirm() && canExecuteAddition(row.tool,input?.content.orEmpty(),after)
}

/** 已配置允许自动新增仍须核对事项、金额或名称。模糊信息一律交给用户复核。 */
internal fun canExecuteAddition(tool: String, input: String, after: JSONObject): Boolean {
    if (Regex("建议|考虑|帮我选|看着|如果|比如|假如|不要|不记|取消|不确定|别记|没花|没买|不想|打算|准备|预算|计划|预计|还是|或者|[？?]").containsMatchIn(input)) return false
    return when (tool) {
        "propose_task" -> Regex("提醒我|添加|新增|创建|新建|待办").containsMatchIn(input) &&
            after.optString("title").takeIf(String::isNotBlank)?.let { input.contains(it,true) }==true
        "propose_entry" -> {
            val money = Regex("""(?<![.0-9])([0-9]+(?:\.[0-9]{1,2})?)\s*(?:元|块)""").findAll(input).singleOrNull()
            val direction = if (Regex("收入|到账|收到|工资|退款").containsMatchIn(input)) "income" else "expense"
            val actual = Regex("记一笔|记账|支出|花了|消费|支付|付了|买了|收入|到账|收到|退款|工资").containsMatchIn(input)
            val title = after.optString("title").trim()
            actual && (title.isEmpty() || input.contains(title,true)) && money!=null && runCatching { parseAmountFen(money.groupValues[1]) }.getOrNull()==parseAmountFen(after.getString("amount")) &&
                after.optString("type")==direction && after.optBoolean("refund")==input.contains("退款")
        }
        "propose_idea" -> "想法" in input && after.optString("content").takeIf(String::isNotBlank)?.let { it in input }==true
        "propose_label" -> Regex("新增|添加|创建|新建").containsMatchIn(input) &&
            after.optString("name").takeIf(String::isNotBlank)?.let { it in input }==true
        else -> false
    }
}

internal fun explicitCompletion(input:String, before:JSONObject, after:JSONObject):Boolean {
    val title = before.optString("title").trim()
    if (title.isBlank()) return false
    // 标题必须完整匹配动作宾语。不能把「去门店取拍子」绑定到「取拍子」。
    val target = "(?:待办事项|待办|任务)?[「『“]?"+Regex.escape(title)+"[」』”]?"
    val command = input.trim().trimEnd('。','！','!').replace(Regex("""^(?:麻烦|请|帮我|把|将|给我)+"""),"").trim()
    val action = if (after.optBoolean("undone")) {
        "(?:(?:取消|撤销)$target(?:的)?(?:完成|打卡)(?:状态)?|$target(?:改回|恢复为|标记为)未完成)"
    } else {
        "(?:(?:完成|打卡|勾选)$target|$target(?:已?完成了?|已?打卡了?|做完了?|标记(?:为)?已?完成|勾选完成)|标记$target(?:为)?已?完成)"
    }
    return Regex(action,RegexOption.IGNORE_CASE).matches(command)
}
