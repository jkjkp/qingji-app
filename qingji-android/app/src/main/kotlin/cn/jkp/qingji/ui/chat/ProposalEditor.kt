package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import cn.jkp.qingji.domain.interaction.taskReminders
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.ui.components.ReminderOptions
import cn.jkp.qingji.ui.components.TaskDateTimeDialog
import cn.jkp.qingji.ui.components.TaskDateTimeRow
import cn.jkp.qingji.rememberAppContainer
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.DialogTitleWeight
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

internal val proposalLabels = mapOf(
    "originalAmount" to "原币金额", "currency" to "币种代码", "exchangeRate" to "手动汇率", "actualCny" to "实际人民币金额",
    "title" to "标题", "note" to "备注", "amount" to "金额（元）", "category" to "类别",
    "name" to "名称", "type" to "收支", "content" to "内容", "tags" to "标签",
    "startDate" to "开始日期", "startTime" to "开始时间", "dueDate" to "截止日期", "dueTime" to "截止时间",
    "startReminder" to "开始提醒", "dueReminder" to "截止提醒", "reminderPlan" to "提醒", "occurred" to "发生时间",
)

internal fun SessionProposal.editableFields(): List<String> {
    val data = JSONObject(payload)
    if (tool == "propose_delete" || tool == "complete_task" ||
        tool == "propose_label" && data.optString("action") == "delete") return emptyList()
    return when (targetType) {
        "task" -> listOf("title", "note", "startDate", "startTime", "startReminder", "dueDate", "dueTime", "dueReminder", "reminderPlan")
        "entry" -> if (data.has("titleReview")) listOf("title") else
            (if (data.getJSONObject("after").has("currency")) listOf("currency","originalAmount","exchangeRate","actualCny")
             else listOf("amount")) + listOf("category","title","note","occurred")
        "category", "tag" -> listOf("name")
        else -> listOf("content", "title", "tags", "occurred")
    }
}

/** 弹窗持有打开时的版本。其他入口改过任意同批项目，必须回原卡重新审阅。 */
@Composable
internal fun ProposalEditor(
    row: SessionProposal, stale: Boolean, busy: Boolean,
    single: Boolean = false, focus: String? = null, dismiss: () -> Unit, submit: (Map<String, String>) -> Unit,
) {
    val original = remember(row) { JSONObject(row.payload).getJSONObject("after") }
    val changed = remember(row) { mutableStateMapOf<String, String>() }
    val occurred = remember(row) {
        original.optString("occurred").ifEmpty {
            Instant.ofEpochMilli(original.optLong("timestamp")).atZone(ZoneId.systemDefault())
                .toLocalDateTime().withSecond(0).withNano(0).toString()
        }
    }
    fun initial(key: String) = when {
        key == "occurred" -> occurred
        key == "exchangeRate" && original.optString("fxProvider") == "Frankfurter" -> ""
        else -> original.optString(key)
    }
    fun value(key: String) = changed[key] ?: initial(key)
    fun change(key: String, text: String) {
        if (text == initial(key)) changed.remove(key) else changed[key] = text
    }
    val endpoint = when (focus) {
        "startDate", "startTime" -> "start"
        "dueDate", "dueTime" -> "due"
        else -> null
    }
    if (!stale && (focus == "occurred" || endpoint != null)) {
        val past = endpoint == null
        TaskDateTimeDialog(when (endpoint) { "start" -> "开始"; "due" -> "截止"; else -> "发生时间" },
            if (past) occurred.substringBefore("T") else initial(endpoint+"Date"),
            if (past) occurred.substringAfter("T") else initial(endpoint+"Time"),
            onDismiss = dismiss, allowClear = !past, requireTime = past, pastShortcuts = past,
            onConfirm = { date,time ->
                if (past) change("occurred",date+"T"+time) else {
                    change(endpoint+"Date",date)
                    change(endpoint+"Time",time)
                }
                if (!busy && changed.isNotEmpty()) submit(changed.toMap()) else dismiss()
            })
        return
    }
    val fields = row.editableFields().filter { !it.endsWith("Reminder") && !it.endsWith("Time") &&
        (focus == null || focus == it) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(focus?.let { "编辑"+proposalLabels.getValue(it) } ?: "编辑内容", fontWeight = DialogTitleWeight) },
        text = {
            if (stale) Text("内容已变化，请关闭后重新核对。", color = MaterialTheme.colorScheme.error)
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (focus == null && single && row.targetId==null && row.tool in setOf("propose_task","propose_idea") &&
                    JSONObject(row.payload).optInt("draftProtocol")==CURRENT_PROTOCOL) {
                    val task = row.tool=="propose_task"
                    TextButton({ submit(mapOf("convertTo" to if (task) "idea" else "task")) },
                        enabled = !busy && changed.isEmpty()) {
                        Text(if (task) "改为想法预览（只保留标题和备注文字）"
                            else "改为待办预览（只保留标题和正文）")
                    }
                }
                fields.forEach { name ->
                    if (name == "currency") Text("默认按发生日换算，可改填汇率或实际人民币金额。")
                    val label = proposalLabels.getValue(name)
                    if (name == "occurred") {
                        TaskDateTimeRow(label,value(name).substringBefore("T"),value(name).substringAfter("T"),
                            occurrence = true) { date,time -> change(name,date+"T"+time) }
                    } else if (name.endsWith("Date")) {
                        val timeKey = name.removeSuffix("Date")+"Time"
                        TaskDateTimeRow(label.removeSuffix("日期"),value(name),value(timeKey)) { date,time ->
                            change(name,date)
                            change(timeKey,time)
                        }
                    } else if (name == "reminderPlan") {
                        val start = value("startDate").isNotBlank()
                        val repeating = value("repeatRule").isNotBlank()
                        val due = value("dueDate").isNotBlank() || repeating
                        val plan = changed[name]?.let { ReminderPlan.decode(it) } ?: original.taskReminders()
                        val schedule = try {
                            TaskSchedule.parse(value("startDate"), value("startTime"), value("dueDate"), value("dueTime"))
                        } catch (_: java.time.DateTimeException) { null }
                        ReminderOptions(plan.forSchedule(start,due),start,due,value("title"),repeating,
                            singleMode = !start && due, schedule = schedule) { changed[name] = it.encode() }
                    } else {
                        if (focus == "category") {
                            val ledger = rememberAppContainer()?.ledger
                            val categories = remember(ledger) { ledger?.observeCategories() }
                                ?.collectAsState(emptyList())?.value.orEmpty().filterNot { it.isDeleted }
                            if (categories.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    categories.forEach { category ->
                                        FilterChip(value(name) == category.name, { change(name,category.name) },
                                            label = { Text(category.name) })
                                    }
                                }
                                return@forEach
                            }
                        }
                        val other = when (name) {
                            "actualCny" -> "exchangeRate"
                            "exchangeRate" -> "actualCny"
                            else -> null
                        }
                        if (focus != null && other != null) Text(if (name == "exchangeRate")
                            "1 ${original.getString("currency")} 可兑换的人民币金额" else "按实际人民币金额记账，替代参考换算。")
                        val decimal = other != null || name == "amount" || name == "originalAmount"
                        OutlinedTextField(
                            if (other in changed) "" else value(name), {
                                if (other != null) changed.remove(other)
                                change(name,it)
                            },
                            modifier = Modifier.fillMaxWidth().dismissKeyboardOutside(),
                            singleLine = decimal || name == "currency" || row.targetType == "entry" && name == "title",
                            keyboardOptions = if (decimal) KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                else KeyboardOptions.Default,
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (stale) TextButton(dismiss) { Text("关闭") }
            else TextButton({ submit(changed.toMap()) }, Modifier.keyboardTap(), enabled = !busy && changed.isNotEmpty()) {
                Text("保存修改")
            }
        },
        dismissButton = {
            if (!stale) TextButton(dismiss) { Text("取消编辑", fontWeight = SecondaryActionWeight) }
        },
    )
}
