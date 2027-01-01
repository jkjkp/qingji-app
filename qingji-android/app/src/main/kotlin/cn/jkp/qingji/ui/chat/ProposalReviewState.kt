package cn.jkp.qingji.ui.chat

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import org.json.JSONArray
import org.json.JSONObject

/** 仅在当前会话页面保留实际进入视口的版本。原卡和审阅入口共享勾选，换页不扩大范围。 */
internal class ProposalReviewState {
    var composerTop by androidx.compose.runtime.mutableFloatStateOf(0f)
    val selection = mutableStateMapOf<String, Set<Long>>()
    private val seen = mutableMapOf<String,Int>()

    fun observe(batch: String, revision: Int): Modifier {
        val bottom = composerTop
        return Modifier.onGloballyPositioned { layout ->
            if (!layout.isAttached) return@onGloballyPositioned
            val rect = layout.boundsInWindow()
            if (rect.bottom<=bottom && rect.height >= layout.size.height-1 && layout.size.height>0)
                seen[batch] = revision
        }
    }

    fun snapshot(drafts: List<ChatDraft>) = JSONArray().apply {
        for ((card,rows) in drafts) {
            val batch = card.batchId ?: continue
            if (seen[batch]!=card.revision || card.draftSuspended) continue
            val selected = selection[batch]?.intersect(rows.map { it.id }.toSet()) ?: continue
            if (selected.isEmpty()) continue
            put(JSONObject().put("id",card.id).put("owner",card.messageId).put("revision",card.revision)
                .put("batch",batch).put("selected",JSONArray(selected.sorted())))
        }
    }
}

internal val LocalProposalReview = compositionLocalOf<ProposalReviewState?> { null }

/** 只有本地生成的、带真实原消息关联的回执才允许附加入口。 */
internal fun SessionMessage.reviewComponent(
    card: SessionInteraction?, live: Map<String,List<SessionProposal>>,
): ChatBlock? {
    if (role!="assistant" || kind!="message" || card==null || card.type!="proposal" ||
        card.conversationId!=conversationId || card.messageId!=replyToMessageId || card.batchId==null) return null
    val mode = payload?.let { JSONObject(it).optString("reviewEntry") }
    if (mode!="open" && mode!="link") return null
    if (card.decisionStatus!="pending")
        return ChatBlock.Proposal("r$id",card,emptyList(),emptyList(),legacyQuestion=false,review=mode)
    val rows = live[card.batchId].orEmpty()
    if (rows.isEmpty() || rows.any { it.conversationId!=conversationId || it.turnId!=card.turnId || it.status!="placed" })
        return ChatBlock.Notice("r$id","当前内容不可用，请重新核对。")
    return ChatBlock.Proposal("r$id",card,rows,proposalItems(card),legacyQuestion=false,review=mode)
}
