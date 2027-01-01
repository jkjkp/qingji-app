package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.isInlineQuestion
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.domain.interaction.InteractionAction
import cn.jkp.qingji.domain.interaction.InteractionType
import cn.jkp.qingji.domain.interaction.LocalWidget
import cn.jkp.qingji.domain.interaction.ReplyFact
import cn.jkp.qingji.domain.interaction.replyText
import cn.jkp.qingji.ui.theme.metadata
import org.json.JSONObject

private fun SessionInteraction.answer(): String? = runCatching {
    val data = JSONObject(response ?: return null)
    val raw = data.optString("text")
    when {
        isInlineQuestion -> if (decisionStatus == "answered") raw else ""
        !data.isNull("answer") -> data.getString("answer")
        data.optString("source") != "button" -> raw
        type == InteractionType.Choice -> raw.removePrefix("选择：")
        type == InteractionType.Input -> raw.removePrefix("填写：")
        else -> raw
    }.takeIf { it.isNotBlank() }
}.getOrNull()

/** 只调整有原卡、原按钮和选择凭据的展示文案。手输原话与缺少关联的旧消息原样保留。 */
internal fun SessionMessage.buttonText(card: SessionInteraction?): String? {
    if (card == null || card.responseMessageId != id || card.messageId != replyToMessageId) return content
    return runCatching {
        val data = JSONObject(payload ?: return content)
        if (data.optString("source") != "button") return content
        when (data.optString("action")) {
            InteractionAction.Respond -> card.answer()
            InteractionAction.Confirm -> {
                val ids = data.getJSONArray("selected")
                val selected = (0 until ids.length()).map { ids.getLong(it) }.toSet()
                val entries = proposalItems(card)
                if (selected.isEmpty() || selected.size != ids.length() ||
                    !entries.map { it.id }.containsAll(selected)) return content
                if (JSONObject(card.definition).has("reviewQuery")) "确认补齐 ${selected.size} 笔"
                else if (entries.size > 1) replyText(InteractionAction.Confirm,
                    entries.map { ReplyFact(it.tool, it.targetType, it.action) }, selected.size)
                else content
            }
            else -> content
        }
    }.getOrNull() ?: content
}

@Composable
internal fun ResolvedAnswer(row: SessionInteraction, options: List<LocalWidget.Option>) {
    val answer = row.answer()
    val versioned = row.isInlineQuestion
    val selectedId = if (!versioned) null else runCatching {
        JSONObject(row.response ?: "{}").takeIf {
            it.optString("type") == "option_selected" && it.optLong("interaction_id") == row.id &&
                it.optInt("revision") == row.revision
        }?.optString("option_id")
    }.getOrNull()
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (options.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { option ->
                val selected = if (versioned) option.id == selectedId else answer == option.label
                Surface(shape = RoundedCornerShape(16.dp),
                    color = if (selected) colors.primaryContainer else colors.surfaceVariant,
                    contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant) {
                    Text(option.label, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Text(listOfNotNull(statusLabel(row), answer.takeIf { selectedId==null }).joinToString(" · "),
            style = MaterialTheme.typography.metadata, color = colors.onSurfaceVariant)
    }
}

internal fun SessionInteraction.operationLabel(single: ProposalItem?): String {
    if (single == null || executionStatus != "succeeded") return statusLabel(this).ifBlank { "等待处理" }
    return when (single.tool) {
        "propose_delete" -> "已删除"
        "propose_edit" -> "已修改"
        "complete_task" -> when (single.action) {
            "complete" -> "已完成"
            "undo_completion" -> "已恢复为未完成"
            else -> "操作成功"
        }
        "propose_label" -> when (single.action) {
            "delete" -> "已删除"
            "rename" -> "已修改"
            else -> "已添加"
        }
        else -> "已保存"
    }
}
