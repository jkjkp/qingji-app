package cn.jkp.qingji.ui.chat

import android.os.Bundle
import cn.jkp.qingji.agent.DraftReference
import cn.jkp.qingji.data.conversation.session.ChatSlice
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionProposal
import org.json.JSONObject

/** 校验用户主动点选的字段引用。只保留已放置、可追溯到原卡的提案，不依赖当前页。 */
internal data class ChatDraft(val card: SessionInteraction, val rows: List<SessionProposal>) {
    val suspended = card.draftSuspended
}

internal fun ChatSlice.chatDrafts(cid: String): List<ChatDraft> {
    if (cards.isEmpty()) return emptyList()
    val batches = cards.filter { it.status == "placed" && it.conversationId == cid }.groupBy { it.batchId }
    return interactions.mapNotNull { card ->
        if (card.type != "proposal" || card.decisionStatus != "pending" || card.conversationId != cid ||
            card.batchId == null) return@mapNotNull null
        val rows = batches[card.batchId] ?: return@mapNotNull null
        if (rows.any { it.turnId != card.turnId }) return@mapNotNull null
        ChatDraft(card, rows)
    }
}

internal fun SessionProposal.needsTitle(): Boolean {
    val data = JSONObject(payload)
    return data.has("titleReview") && data.getJSONObject("after").optString("title").isBlank()
}

internal fun SessionProposal.draftTitle(): String {
    val payload = runCatching { JSONObject(this.payload) }.getOrNull()
    val fields = listOfNotNull(payload?.optJSONObject("after"), payload?.optJSONObject("before"))
    val title = fields.firstNotNullOfOrNull { obj ->
        listOf("title", "name", "content", "category", "note").firstNotNullOfOrNull {
            obj.optString(it).trim().takeIf(String::isNotBlank)
        }
    }
    val amount = fields.firstNotNullOfOrNull { it.optString("amount").takeIf(String::isNotBlank) }
    val name = title?.lineSequence()?.firstOrNull()?.let { if (it.length > 36) it.take(35) + "…" else it }
    return listOfNotNull(name, amount?.let { "¥$it" }).joinToString(" · ")
        .ifBlank { describe(this).substringBefore('\n') }
}

/** 旋转只保存引用的身份，绝不将交互定义、正文或旧版提案拷入 Bundle。 */
internal data class DraftTarget(
    val cid: String, val id: Long, val message: Long, val batch: String, val revision: Int,
    val item: Long?, val field: String?,
) {
    fun resolve(drafts: List<ChatDraft>): DraftReference? {
        val current = drafts.singleOrNull { it.card.id == id && it.card.conversationId == cid } ?: return null
        if (current.suspended || current.card.revision != revision || current.card.messageId != message ||
            current.card.batchId != batch || item != null && current.rows.none { it.id == item }) return null
        return DraftReference(current.card, field, item)
    }

    fun label(drafts: List<ChatDraft>): String {
        val rows = drafts.find { it.card.id == id && it.card.conversationId == cid }?.rows.orEmpty()
        val index = if (item == null) 0 else rows.indexOfFirst { it.id == item }
        val title = rows.getOrNull(index)?.draftTitle() ?: "原消息"
        val prefix = if (rows.size <= 1) "" else if (item == null) "等 ${rows.size} 项" else "第 ${index + 1} 项"
        val name = if (title.length > 15) title.take(14) + "…" else title
        return listOfNotNull(prefix.takeIf { it.isNotBlank() && item != null },
            if (item == null) name + prefix else name, field?.let { proposalLabels[it] }).joinToString(" · ")
    }

    fun snapshot() = Bundle().apply {
        putString("cid",cid)
        putLong("id",id)
        putLong("message",message)
        putString("batch",batch)
        putInt("rev",revision)
        item?.let { putLong("item",it) }
        putString("field",field)
    }

    companion object {
        fun from(card: SessionInteraction, item: Long? = null, field: String? = null) = DraftTarget(
            card.conversationId, card.id, card.messageId, requireNotNull(card.batchId), card.revision, item, field)

        fun restore(bundle: Bundle) = with(bundle) {
            DraftTarget(getString("cid").orEmpty(), getLong("id"), getLong("message"), getString("batch").orEmpty(),
                getInt("rev"), if (containsKey("item")) getLong("item") else null, getString("field"))
        }
    }
}
