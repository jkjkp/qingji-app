package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.theme.QingjiSpacing
import kotlinx.coroutines.delay

internal fun org.json.JSONObject.reviewFields(): List<cn.jkp.qingji.domain.interaction.ProposalDetail>? {
    val array = optJSONArray("reviewFields") ?: return null
    return List(array.length()) { index ->
        val obj = array.getJSONObject(index)
        cn.jkp.qingji.domain.interaction.ProposalDetail(obj.opt("key") as? String,
            obj.getString("label"),obj.getString("text"))
    }
}

private data class DetailValue(val field: String?, val text: String)
private data class DetailLine(val label: String, val cells: List<DetailValue>, val primary: Boolean = false)
private val labelKeys = proposalLabels.entries.associate { it.value to it.key } + ("金额" to "amount")

/** 新卡按已核对的快照读取。只有没有分字段快照的旧卡按行解析。 */
private fun detailLines(
    summary: String, structured: List<cn.jkp.qingji.domain.interaction.ProposalDetail>?,
): List<DetailLine> {
    val adding = summary.startsWith("新增")
    val edit = summary.startsWith("修改账目") || summary.startsWith("补齐账目标题")
    val lines = structured?.map { it.line } ?: summary.lines().drop(1).filter { it.isNotBlank() }
    val primaryIndex = if (!edit && structured?.any { it.key=="originalAmount" } == true)
        structured.indexOfFirst { it.key=="amount" }
    else lines.indexOfFirst { line ->
        if (edit) " → " in line || line.startsWith("标题  ")
        else line.substringBefore("  ") in setOf("标题", "金额（元）", "内容", "名称")
    }
    val details = mutableListOf<DetailLine>()
    var index = 0
    while (index < lines.size) {
        val primary = index == primaryIndex
        val line = lines[index++]
        val item = structured?.get(index-1)
        val label = item?.label ?: line.substringBefore("  ", "")
        val key = if (item==null) labelKeys[label] else item.key
        var value = item?.text ?: line.substringAfter("  ", line)
        if (primary) {
            val text = when {
                edit -> line
                key == "amount" -> value.split(" → ").joinToString(" → ") { if (it.startsWith("约 ")) "约 ¥"+it.removePrefix("约 ") else "¥$it" }
                else -> value
            }
            details.add(0, DetailLine("", listOf(DetailValue(key, text)), true))
            continue
        }
        // 仅合并没有信息差的新增摘要。修改的前后值、历史动作和有意义的备注都要保留。
        if (adding && key == "note" && "标题  $value" in lines) continue
        if (adding && label == "退款" && value == "否") continue
        if (adding && key in setOf("startReminder", "dueReminder") && value == "否" &&
            lines.none { it.startsWith(label.removeSuffix("提醒") + "时间  ") }) continue
        if (key == "startDate" || key == "dueDate") {
            val prefix = label.removeSuffix("日期")
            val time = lines.getOrNull(index)
            if (time != null && time.startsWith(prefix + "时间  ") && "→" !in time && "→" !in value) {
                val cells = mutableListOf(DetailValue(key, value), DetailValue(labelKeys[prefix + "时间"], time.substringAfter("  ")))
                index++
                val end = lines.getOrNull(index + 1)
                if (key == "startDate" && lines.getOrNull(index) == "截止日期  $value" &&
                    end != null && end.startsWith("截止时间  ") && "→" !in end) {
                    // 同日区间的共享日期只展示一次，点击日期的单独改动由「编辑」完成。
                    cells[0] = DetailValue(null, value)
                    cells += DetailValue("dueTime", end.substringAfter("  "))
                    index += 2
                }
                details += DetailLine(if (cells.size == 3) "时段" else prefix, cells)
                continue
            }
        }
        if (key == "startReminder" && value == "是" && lines.getOrNull(index) == "截止提醒  是") {
            details += DetailLine("提醒", listOf(DetailValue(key, "开始时"), DetailValue("dueReminder", "截止时")))
            index++
            continue
        }
        if (key == "startReminder" || key == "dueReminder") {
            value = value.split(" → ").joinToString(" → ") {
                when (it) { "是" -> "已开启"; "否" -> "已关闭"; else -> it }
            }
        }
        details += DetailLine(label, listOf(DetailValue(key, value)))
    }
    return details
}

@Composable
internal fun ProposalDetails(
    summary: String, fields: List<String>, busy: Boolean, reference: ((String) -> Unit)?,
    reviewFields: List<cn.jkp.qingji.domain.interaction.ProposalDetail>? = null,
    quickEdit: ((String) -> Unit)? = null,
) {
    val lines = remember(summary,reviewFields) { detailLines(summary,reviewFields) }
    val cells = remember(lines) { lines.flatMap { it.cells }.toSet() }
    var previous by remember { mutableStateOf(cells) }
    var changed by remember { mutableStateOf(emptySet<DetailValue>()) }
    LaunchedEffect(cells) {
        changed = cells - previous
        previous = cells
        if (changed.isNotEmpty()) {
            delay(1600)
            changed = emptySet()
        }
    }
    val width = when (lines.maxOfOrNull { it.label.length } ?: 0) {
        in 0..2 -> 36.dp
        in 3..4 -> 56.dp
        else -> 72.dp
    }
    // 单端时间保留原摘要格式。成对起止按端点分开，确认前后保持相同几何尺寸。
    val paired = lines.count { it.cells.size > 1 && it.label != "提醒" } > 1
    Column(Modifier.fillMaxWidth().padding(bottom = QingjiSpacing.GapXs)) {
        lines.forEach { line ->
            val compact = line.cells.size == 1 || line.cells.size == 2 && !paired && line.label != "提醒"
            val cell = if (compact) line.cells.last() else null
            val value = if (compact) line.cells.joinToString("  ") { it.text } else null
            val target = when (cell?.field) {
                "timestamp" -> "occurred"
                "amount" -> if ("actualCny" in fields) "actualCny" else "amount"
                else -> cell?.field
            }?.takeIf { it in fields }
            val direct = target == "occurred" && quickEdit != null
            val highlight = compact && line.cells.any { it in changed }
            Row(Modifier.fillMaxWidth().fieldAction(target, value, busy, highlight, reference, quickEdit),
                horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                verticalAlignment = Alignment.CenterVertically) {
                if (line.label.isNotBlank()) {
                    Text(line.label, Modifier.widthIn(min = width), style = MaterialTheme.typography.bodySmall,
                        color = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (compact) {
                    val textStyle = when {
                        line.primary && cell?.field == "amount" -> MaterialTheme.typography.titleMedium.copy(
                            fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
                        line.primary -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                        else -> MaterialTheme.typography.bodyMedium
                    }
                    Text(value.orEmpty(), Modifier.weight(1f), style = textStyle,
                        color = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                } else {
                    TimeValues(line.cells, fields, changed, busy, reference, quickEdit, Modifier.weight(1f))
                }
                if (direct) QingjiChevron(Modifier.size(20.dp))
                else if (cell?.field == "timestamp" || cell?.field == "occurred") Spacer(Modifier.width(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimeValues(
    cells: List<DetailValue>, fields: List<String>, changed: Set<DetailValue>, busy: Boolean,
    reference: ((String) -> Unit)?, quickEdit: ((String) -> Unit)?, modifier: Modifier,
) {
    val value: @Composable (Int) -> Unit = { index ->
        val cell = cells[index]
        val updated = cell in changed
        val target = cell.field?.takeIf { it in fields }
        Row(Modifier.fieldAction(target, cell.text, busy, updated, reference, quickEdit), verticalAlignment = Alignment.CenterVertically) {
            if (index == 2 || index == 1 && cell.field == "dueReminder") Text(
                if (index == 2) "– " else "· ", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(cell.text, style = MaterialTheme.typography.bodyMedium,
                color = if (updated) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
        }
    }
    val gap = Arrangement.spacedBy(6.dp)
    FlowRow(modifier, itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) {
        value(0)
        // 优先在日期后换行。整行也放不下起止时刻时，才拆分两个独立的点击目标。
        if (cells.size == 2) value(1) else FlowRow(horizontalArrangement = gap) {
            value(1)
            value(2)
        }
    }
}

@Composable
private fun Modifier.fieldAction(
    key: String?, value: String?, busy: Boolean, updated: Boolean,
    reference: ((String) -> Unit)?, quickEdit: ((String) -> Unit)?,
): Modifier {
    val color = if (updated) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val bounds = sizeIn(minWidth = 48.dp, minHeight = 48.dp)
    val edit = quickEdit?.takeUnless { key?.endsWith("Reminder") == true }
    val direct = edit != null && (key == "occurred" || reference == null)
    val click = if (direct) edit else reference
    val target = if (key == null || click == null) bounds else {
        val label = proposalLabels.getValue(key)
        bounds.testTag("draft-field-$key")
            .combinedClickable(
                enabled = !busy, role = Role.Button,
                onClickLabel = if (direct) "编辑$label" else "引用$label",
                onClick = { click(key) },
                onLongClickLabel = if (!direct && edit != null) "编辑$label" else null,
                onLongClick = if (!direct && edit != null) { { edit(key) } } else null,
            )
            .semantics { contentDescription = "$label，$value" }
    }
    if (!updated) return target
    return target.clip(RoundedCornerShape(8.dp)).background(color).semantics {
        stateDescription = "已更新"
        liveRegion = LiveRegionMode.Polite
    }
}
