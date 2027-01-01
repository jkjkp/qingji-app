package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.idea.normalizeTagName
import cn.jkp.qingji.domain.idea.validateContent
import cn.jkp.qingji.domain.ledger.parseAmountFen
import cn.jkp.qingji.domain.task.TaskSchedule
import java.time.DateTimeException
import org.json.JSONObject

/** 手动、文本和模型共用这一层。未传的字段沿用原值，空串是显式清空，全部验证通过才替换快照。 */
internal suspend fun JSONObject.applyDraftFields(kind: String, fields: Map<String,String>, records: BusinessRecords) {
    require(fields.isNotEmpty()) { "请指定要修改的字段。" }
    val allowed = requireNotNull(draftFields[kind]) { "此操作不支持修改。" }
    require(fields.keys.all { it in allowed }) { "这项内容无法修改，请核对要改的字段。" }
    if (has("titleReview")) require(fields.keys == setOf("title") && !fields["title"].isNullOrBlank()) {
        "补齐操作只能填写标题。"
    }
    require(optString("action") != "delete") { "删除操作不能编辑，请重新选择。" }
    val before = getJSONObject("after")
    val next = JSONObject(before.toString())
    fields.forEach { (key, input) ->
        val value = input.trim()
        when {
            key.endsWith("Reminder") || key == "refund" -> {
                val enabled = when (value) {
                    "true" -> true
                    "false" -> false
                    "" -> if (key.endsWith("Reminder")) false else throw IllegalArgumentException("请指定是否退款。")
                    else -> throw IllegalArgumentException("请指定${draftLabel(key)}应开启还是关闭。")
                }
                next.put(key, enabled)
            }
            key == "occurred" -> {
                require(value.matches(Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}"""))) {
                    "发生时间需要日期和时刻，请使用 YYYY-MM-DDTHH:mm。"
                }
                next.put(key,value)
            }
            key == "tags" -> next.put(key, if (value.isEmpty()) "" else
                value.replace('，',',').split(',').map(::normalizeTagName).distinct().joinToString(","))
            key == "amount" && !before.optBoolean("fxPending") &&
                parseAmountFen(value)==parseAmountFen(before.getString(key)) -> Unit
            key == "content" -> next.put(key,input)
            else -> next.put(key,value)
        }
    }
    when (kind) {
        "task" -> next.prepareSchedule(before, fields.keys)
        "entry" -> {
            if (!before.optBoolean("fxPending")) parseAmountFen(next.getString("amount"))
            require(next.optString("type") in setOf("expense","income")) { "收支类型无效。" }
            require(!next.optBoolean("refund") || next.optString("type") == "income") { "退款必须记为收入。" }
        }
        "idea" -> validateContent(next.getString("content"))
    }
    val changed = fields.keys.toMutableSet()
    if (kind == "task" && !before.has("reminderPlan")) {
        for (edge in listOf("start","due")) {
            val flag = edge+"Reminder"
            val origin = optJSONObject("fieldOrigins")?.optJSONObject(flag)?.optString("source")
            val scheduled = next.optString(edge+"Date").isNotBlank() ||
                (edge == "due" && next.optString("repeatRule").isNotBlank())
            if (scheduled && origin in setOf("manual","user") && before.has(flag)) changed += flag
        }
    }
    try {
        records.normalize(kind,next,before,changed)
    } catch (e: DateTimeException) {
        throw IllegalArgumentException(if (kind == "task") "请检查重复日期和时刻。" else "请检查发生时间。",e)
    } catch (e: NumberFormatException) {
        throw IllegalArgumentException("请检查重复日期或配额。",e)
    }
    if (kind == "tag" || kind == "category") {
        val name = next.getString("name")
        when (optString("action")) {
            "create" -> require(!records.activeLabelExists(kind,name)) { "已有同名记录，请换个名称。" }
            "rename" -> {
                val oldName = getJSONObject("before").getString("name")
                val id = records.activeLabelId(kind,oldName)
                require(name != oldName && !records.labelNameTaken(kind,name,id)) { "名称重复，请换个名称。" }
            }
        }
    }
    if (fields.keys.any { before.optString(it) != next.optString(it) }) remove("postpone")
    put("after",next)
}

private fun JSONObject.schedule() = TaskSchedule.parse(
    optString("startDate"),optString("startTime"),optString("dueDate"),optString("dueTime"),
)

internal class ScheduleOrderConflict : IllegalArgumentException("开始晚于截止，请核对起止时间。")

/** 首次修改已有待办也要在生成卡片前联动，避免确认时才由保存层调整另一端。 */
internal fun JSONObject.prepareTaskEdit(
    before: JSONObject, keys: Set<String>, origins: Map<String,String>,
): Map<String,String> {
    val endpoints = listOf("startDate","startTime","dueDate","dueTime")
    if (endpoints.none { it in keys }) return origins
    prepareSchedule(before,keys)
    val derived = endpoints.filter { it !in keys && optString(it) != before.optString(it) }
    return origins + derived.associateWith { "default" }
}

private fun JSONObject.prepareSchedule(before: JSONObject, keys: Set<String>) {
    val rule = optString("repeatRule")
    if (rule.isNotBlank() && "repeatRule" in keys) {
        val parts = rule.split('|')
        require(parts.size in 5..6 && listOf(parts[2],parts[3]).all { section ->
            section.isEmpty() || section.split(',').none { it.isBlank() }
        }) { "请检查重复规则。" }
    }
    for (edge in listOf("start","due")) {
        val date = edge+"Date"
        val time = edge+"Time"
        for (field in listOf(date,time)) {
            val value = optString(field)
            if (field !in keys || value.isEmpty()) continue
            val pattern = if (field == date) """\d{4}-\d{2}-\d{2}""" else """\d{2}:\d{2}"""
            require(value.matches(Regex(pattern))) { "请检查${draftLabel(field)}的格式。" }
        }
    }
    val next = try { schedule() } catch (e: DateTimeException) {
        throw IllegalArgumentException("请检查开始和截止的日期、时刻。",e)
    }
    val start = next.startDate ?: return
    val end = next.dueDate ?: return
    val inverted = start > end || (start == end && next.startTime != null &&
        next.dueTime != null && next.startTime > next.dueTime)
    if (!inverted) return
    val from = "startDate" in keys || "startTime" in keys
    val until = "dueDate" in keys || "dueTime" in keys
    if (from == until) throw ScheduleOrderConflict()
    // 单端变化与手动表单保持一致。两端都明示时不能擅自替用户选一个。
    val aligned = if (from) before.schedule().withStartChanged(start,next.startTime)
        else before.schedule().withDueChanged(end,next.dueTime)
    put("startDate",aligned.startDate?.toString().orEmpty())
    put("startTime",aligned.startTime?.toString().orEmpty())
    put("dueDate",aligned.dueDate?.toString().orEmpty())
    put("dueTime",aligned.dueTime?.toString().orEmpty())
}
