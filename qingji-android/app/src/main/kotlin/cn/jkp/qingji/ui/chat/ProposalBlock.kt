package cn.jkp.qingji.ui.chat

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
internal fun ProposalBlock(block: ChatBlock.Proposal, busy: Boolean, actions: ChatActions, previous: String = "") {
    if (block.interaction.decisionStatus == "pending" && block.live.isNotEmpty()) {
        val card = block.interaction
        if (block.review=="link") {
            var opened by androidx.compose.runtime.saveable.rememberSaveable(block.id) { mutableStateOf(false) }
            if (!opened) {
                androidx.compose.material3.OutlinedButton({ opened=true }) {
                    Text("查看并确认 · " + block.live.first().draftTitle().take(24))
                }
                return
            }
        }
        val waitingForTime = remember(block.live) { block.live.any { it.awaitingReminderTime() } }
        val needsQuestion = if (block.legacyQuestion) !previous.hasQuestion() else previous.isBlank()
        if (!waitingForTime && needsQuestion && (card.draftSuspended || block.live.none { it.missingRate() })) {
            Text(remember(block.live, card.draftSuspended) { block.live.question(card.draftSuspended) })
        }
        ProposalCard(
            rows = block.live,
            busy = busy,
            edit = actions.edit?.let { edit -> { row, fields -> edit(card, row, fields) } },
            cancel = { actions.cancel(card) },
            resolve = { actions.confirm(card, it) },
            open = actions.open,
            revision = card.revision,
            restore = if (card.draftSuspended) ({ actions.restore(card) }) else null,
            reference = actions.reference?.let { select ->
                { id, field -> select(DraftTarget.from(card, id, field)) }
            },
        )
        return
    }
    val review = remember(block.interaction.definition) {
        runCatching { JSONObject(block.interaction.definition).optJSONObject("reviewQuery") }.getOrNull()
    }
    val batchId = block.interaction.batchId
    val resolvedAt = block.interaction.resolvedTime ?: block.interaction.updatedTime
    var canUndo by remember(block.interaction.id, block.interaction.executionStatus, resolvedAt) {
        mutableStateOf(false)
    }
    LaunchedEffect(block.interaction.id, block.interaction.executionStatus, resolvedAt, batchId) {
        if (block.interaction.executionStatus !in setOf("succeeded","partially_succeeded") || batchId == null) {
            canUndo = false
            return@LaunchedEffect
        }
        val remaining = 5000L - (SystemTimeProvider.nowMillis() - resolvedAt)
        if (remaining in 1..5000) {
            canUndo = true
            delay(remaining)
        }
        canUndo = false
    }
    val undo = if (canUndo && actions.undo != null && batchId != null)
        { { actions.undo.invoke(batchId) } } else null
    if (block.review!=null) {
        androidx.compose.foundation.layout.Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Text(statusLabel(block.interaction))
            if (undo!=null) androidx.compose.material3.TextButton(onClick=undo,enabled=!busy) { Text("撤销") }
        }
        return
    }
    ProposalSurface(
        block.items,
        history = block.interaction, busy = busy,
        retry = if (block.interaction.decisionStatus == "confirmed" && block.interaction.executionStatus == "failed") {
            if (review==null) { { actions.retry(block.interaction) } }
            else { { actions.review(cn.jkp.qingji.domain.interaction.ReviewAction(review.toString(),
                cn.jkp.qingji.domain.interaction.ReviewAction.Mode.Refresh)) } }
        } else null,
        undo = undo,
    )
}
