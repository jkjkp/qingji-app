package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.testTag
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.domain.interaction.proposalAction
import cn.jkp.qingji.ui.components.rememberReminderDefaultTime
import cn.jkp.qingji.ui.theme.QingjiRadius
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import org.json.JSONObject

internal fun describe(row: SessionProposal): String =
    cn.jkp.qingji.domain.interaction.proposalSummary(row.payload,row.tool,row.targetType)

@Composable
internal fun ProposalCard(
    rows: List<SessionProposal>,
    busy: Boolean,
    edit: ((SessionProposal, Map<String, String>) -> Unit)? = null,
    cancel: (() -> Unit)? = null,
    open: ((String, Long) -> Unit)? = null,
    revision: Int = 0,
    restore: (() -> Unit)? = null,
    reference: ((Long, String) -> Unit)? = null,
    resolve: (Set<Long>) -> Unit,
) {
    var editing by remember { mutableStateOf<Pair<SessionProposal, Int>?>(null) }
    editing?.let { (row, version) ->
        ProposalEditor(row, version != revision || row !in rows || restore != null, busy,
            single = rows.size==1, dismiss = { editing = null },
            submit = { edit?.invoke(row, it); editing = null })
    }
    val pending = remember(rows) { rows.filter { it.needsTitle() }.map { it.id }.toSet() }
    var selected by androidx.compose.runtime.saveable.rememberSaveable(rows.first().batchId,
        stateSaver=androidx.compose.runtime.saveable.Saver<Set<Long>,LongArray>(
            save={it.toLongArray()},restore={it.toSet()})) {
        mutableStateOf(rows.map { it.id }.toSet() - pending)
    }
    val chosen = if (rows.size==1 && pending.isEmpty()) setOf(rows.first().id) else selected - pending
    val needsDefault = remember(rows) { rows.any { it.needsReminderTime() } }
    val fallback = if (needsDefault) rememberReminderDefaultTime() else null
    val items = remember(rows, fallback) { rows.map {
        val action = JSONObject(it.payload).proposalAction(it.tool)
        val display = cn.jkp.qingji.domain.interaction.proposalDisplay(it.payload,it.tool,it.targetType,fallback)
        ProposalItem(it.id, display.summary, it.tool, it.targetType, action,display.fields)
    } }
    ProposalSurface(
        items, busy = busy, selected = chosen, missing=pending.size,
        inspect = if (open!=null && rows.all { JSONObject(it.payload).has("titleReview") }) {
            { id -> rows.find { it.id==id }?.targetId?.let { open("LEDGER",it) } }
        } else null,
        toggle = { id -> if (id in pending) editing = rows.first { it.id==id } to revision else selected = if (id in selected) selected - id else selected + id },
        edit = if (edit == null) null else { id -> editing = rows.first { it.id == id } to revision },
        cancel = { cancel?.invoke() ?: resolve(emptySet()) },
        confirm = { resolve(chosen) },
        restore = restore,
        waitingForTime = remember(rows) { rows.any { it.awaitingReminderTime() } },
        reference = reference,
        fields = remember(rows) { rows.associate { it.id to it.editableFields() } },
    )
}

private fun SessionProposal.needsReminderTime(): Boolean {
    if (targetType != "task") return false
    val data = JSONObject(payload)
    return listOfNotNull(data.optJSONObject("before"), data.optJSONObject("after")).any { row ->
        row.optString("repeatRule").isBlank() && listOf("start", "due").any {
            (row.has("reminderPlan") || data.opt("draftProtocol") == 3 && row.optBoolean(it + "Reminder")) &&
                row.optString(it + "Date").isNotBlank() && row.optString(it + "Time").isBlank()
        }
    }
}

private fun ProposalItem.canEdit() = tool !in setOf("propose_delete", "complete_task") &&
    !(tool == "propose_label" && action == "delete")

private fun ProposalItem.actionLabel() = when (tool) {
    "propose_delete" -> "确认删除"
    "propose_edit" -> "确认修改"
    "complete_task" -> if (action == "undo_completion") "确认恢复" else "确认完成"
    "propose_entry" -> "确认记账"
    "propose_task" -> "确认添加"
    "propose_idea" -> "保存想法"
    "propose_label" -> when (action) {
        "create" -> "确认添加"
        "rename" -> "确认修改"
        "delete" -> "确认删除"
        else -> "确认"
    }
    else -> "确认"
}

/** 两种状态共享内容区，历史只读。展示快照不参与业务写入。 */
@Composable
internal fun ProposalSurface(
    items: List<ProposalItem>,
    history: SessionInteraction? = null,
    busy: Boolean = false,
    selected: Set<Long> = emptySet(),
    toggle: (Long) -> Unit = {},
    edit: ((Long) -> Unit)? = null,
    cancel: () -> Unit = {},
    confirm: () -> Unit = {},
    retry: (() -> Unit)? = null,
    undo: (() -> Unit)? = null,
    inspect: ((Long)->Unit)? = null,
    missing: Int = 0,
    restore: (() -> Unit)? = null,
    reference: ((Long, String) -> Unit)? = null,
    fields: Map<Long, List<String>> = emptyMap(),
    waitingForTime: Boolean = false,
) {
    if (items.isEmpty()) return
    val editable = history == null && restore == null
    val batch = items.size > 1
    val colors = MaterialTheme.colorScheme
    val chosen = remember(history?.response, selected) {
        if (history == null) selected else runCatching {
            val ids = JSONObject(history.response ?: "{}").getJSONArray("selected")
            (0 until ids.length()).map { ids.getLong(it) }.toSet()
        }.getOrNull()
    }
    val danger = items.any { it.tool == "propose_delete" || (it.tool == "propose_label" && it.action == "delete") }
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().testTag("proposal-card").semantics { isTraversalGroup = true },
        shape = RoundedCornerShape(QingjiRadius.Md),
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = QingjiSpacing.CardPadding, vertical = QingjiSpacing.GapSm)) {
            val review=items.all { it.summary.startsWith("补齐账目标题") }
            if (waitingForTime) Text("待补充提醒时间", style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            var expanded by androidx.compose.runtime.saveable.rememberSaveable(history?.id) { mutableStateOf(true) }
            if (batch && history==null) {
                val unit = if (items.all { it.targetType=="entry" }) "笔" else "项"
                Text("本批 ${items.size} $unit · 已选 ${selected.size} $unit" +
                if (missing>0) " · 待补充 $missing 笔" else "",
                style=MaterialTheme.typography.titleSmall)
            }
            val collapse=history!=null && batch
            if (collapse) {
                TextButton({ expanded=!expanded }) {
                    val unit = if (items.all { it.targetType=="entry" }) "笔" else "项"
                    Text(if (expanded) "收起明细" else "展开本批 ${items.size} $unit ›")
                }
            }
            if (!collapse || expanded) items.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                if (batch) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(item.id in chosen.orEmpty(),
                        modifier = Modifier.size(48.dp).semantics {
                            contentDescription = "第 ${index + 1} 项"
                            if (!editable && chosen != null) stateDescription =
                                if (item.id in chosen) "已选" else "未选"
                        },
                        onCheckedChange = if (editable) { _ -> toggle(item.id) } else null,
                        enabled = editable && !busy)
                    val accent = if (item.tool == "propose_delete" || (item.tool == "propose_label" && item.action == "delete")) colors.error else colors.tertiary
                    Text(item.summary.lineSequence().first().ifBlank { "确认项" }, Modifier.weight(1f),
                        color = accent, style = MaterialTheme.typography.metadata)
                    if (editable && edit != null && item.canEdit()) {
                        TextButton({ edit(item.id) }, enabled = !busy) { Text("编辑", fontWeight = SecondaryActionWeight) }
                    } else if (history?.decisionStatus == "confirmed" && chosen != null && item.id !in chosen) {
                        Text("已跳过", color = colors.onSurfaceVariant, style = MaterialTheme.typography.metadata)
                    }
                }
                key(item.id) {
                    if ('\n' !in item.summary && !batch && history == null) {
                        Text(item.summary, Modifier.padding(vertical = 8.dp))
                    } else ProposalDetails(item.summary, fields[item.id].orEmpty(), busy,
                        if (!editable || reference == null) null else { name -> reference(item.id, name) },item.reviewFields)
                }
                if (inspect!=null) TextButton({ inspect(item.id) },enabled=!busy) { Text("查看原账目 ›") }
            }
            HorizontalDivider(color = colors.outlineVariant)
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 48.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm, Alignment.End)) {
                if (history == null) {
                    TextButton(cancel, enabled = !busy) { Text("取消", fontWeight = SecondaryActionWeight, color = colors.onSurfaceVariant) }
                    if (!batch && editable && edit != null && items.single().canEdit()) {
                        TextButton({ edit(items.single().id) }, enabled = !busy) { Text("编辑", fontWeight = SecondaryActionWeight) }
                    }
                    if (restore != null) Button(restore, enabled = !busy) { Text("继续") }
                    else if (!waitingForTime) Button(confirm, enabled = !busy && selected.isNotEmpty(),
                        colors = if (danger) ButtonDefaults.buttonColors(containerColor = colors.error)
                            else ButtonDefaults.buttonColors()) {
                        Text(when {
                            items.all { it.summary.startsWith("补齐账目标题") } -> "确认补齐 ${selected.size} 笔"
                            batch -> "确认所选（${selected.size}）"
                            else -> items.single().actionLabel()
                        })
                    }
                } else {
                    Text(if (batch) resultText(history) else items.single().summary.substringBefore('\n'), Modifier.weight(1f),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    val label = history.operationLabel(items.singleOrNull())
                    val ink = when (history.executionStatus) {
                        "failed" -> colors.error
                        "succeeded" -> colors.tertiary
                        else -> colors.onSurfaceVariant
                    }
                    if (history.executionStatus=="succeeded") {
                        cn.jkp.qingji.ui.components.QingjiIcon(cn.jkp.qingji.ui.components.ActionIcon.Check,
                            size=16.dp,tint=ink)
                    }
                    val automatic = remember(history.response) {
                        runCatching { JSONObject(history.response.orEmpty()).optString("source")=="auto" }.getOrDefault(false)
                    }
                    Text(if (automatic && history.executionStatus=="succeeded") "自动执行 · $label" else label,
                        color=ink, style=MaterialTheme.typography.metadata)
                    if (undo != null) TextButton(undo, enabled = !busy) { Text("撤销") }
                    if (retry != null) TextButton(retry, enabled = !busy) { Text(if (review) "刷新预览" else "重试") }
                }
            }
        }
    }
}
