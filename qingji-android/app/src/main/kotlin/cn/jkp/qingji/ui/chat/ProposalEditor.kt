package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import cn.jkp.qingji.domain.interaction.taskReminders
import cn.jkp.qingji.domain.task.ReminderPlan
import cn.jkp.qingji.domain.task.TaskSchedule
import cn.jkp.qingji.ui.components.ReminderOptions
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
        "entry" -> if (data.has("titleReview")) listOf("title") else listOf("amount", "category", "title", "note", "occurred")
        "category", "tag" -> listOf("name")
        else -> listOf("content", "tags", "occurred")
    }
}

/** 弹窗持有打开时的版本。其他入口改过任意同批项目，必须回原卡重新审阅。 */
@Composable
internal fun ProposalEditor(
    row: SessionProposal, stale: Boolean, busy: Boolean,
    single: Boolean = false, dismiss: () -> Unit, submit: (Map<String, String>) -> Unit,
) {
    val original = remember(row) { JSONObject(row.payload).getJSONObject("after") }
    val fields = remember(row) { row.editableFields().filterNot { it.endsWith("Reminder") } }
    val changed = remember(row) { mutableStateMapOf<String, String>() }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("编辑内容", fontWeight = DialogTitleWeight) },
        text = {
            if (stale) Text("内容已变化，请关闭后重新核对。", color = MaterialTheme.colorScheme.error)
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (single && row.targetId==null && row.tool in setOf("propose_task","propose_idea") &&
                    JSONObject(row.payload).optInt("draftProtocol")==3) {
                    val task = row.tool=="propose_task"
                    TextButton({ submit(mapOf("convertTo" to if (task) "idea" else "task")) },
                        enabled = !busy && changed.isEmpty()) {
                        Text(if (task) "改为想法预览（只保留标题和备注文字）"
                            else "改为待办预览（只保留标题和正文）")
                    }
                }
                fields.forEach { name ->
                    val label = proposalLabels.getValue(name)
                    if (name == "reminderPlan") {
                        fun value(key: String) = changed[key] ?: original.optString(key)
                        val start = value("startDate").isNotBlank()
                        val repeating = value("repeatRule").isNotBlank()
                        val due = value("dueDate").isNotBlank() || repeating
                        val plan = changed[name]?.let { ReminderPlan.decode(it) } ?: original.taskReminders()
                        // 表单可能还在逐字输入日期，只有可解析的时间才参与预览。
                        val schedule = try {
                            TaskSchedule.parse(value("startDate"), value("startTime"), value("dueDate"), value("dueTime"))
                        } catch (_: java.time.DateTimeException) { null }
                        ReminderOptions(plan.forSchedule(start,due),start,due,value("title"),repeating,
                            singleMode = !start && due, schedule = schedule) { changed[name] = it.encode() }
                    } else {
                        val time = if (name == "occurred" && original.has("timestamp"))
                            Instant.ofEpochMilli(original.getLong("timestamp")).atZone(ZoneId.systemDefault())
                                .toLocalDateTime().withSecond(0).withNano(0).toString() else ""
                        OutlinedTextField(
                            changed[name] ?: original.optString(name, time), { changed[name] = it },
                            modifier = Modifier.fillMaxWidth().dismissKeyboardOutside(),
                            singleLine = row.targetType == "entry" && name == "title",
                            label = { Text(if (name == "occurred") "发生时间（日期T时刻）" else label) },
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
