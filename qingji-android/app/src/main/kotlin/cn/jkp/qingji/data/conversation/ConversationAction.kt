package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.SessionTransaction
import cn.jkp.qingji.domain.interaction.replyText
import org.json.JSONObject
import java.util.UUID

/** 追加已接受的本地操作。与状态变化在同一次会话提交中完成，不能再次触发模型或业务写入。 */
internal fun SessionTransaction.recordAction(
    action: String, now: Long, turnId: Long?, card: SessionInteraction? = null,
) {
    val text = requireNotNull(replyText(action, emptyList(), 0))
    insert(SessionMessage(conversationId = state.id, turnId = turnId, seq = 0,
        role = "user", kind = "action_response", status = "complete", content = text,
        payload = JSONObject().put("source", "button").put("action", action).toString(),
        replyToMessageId = card?.messageId, interactionId = card?.id, actionKey = UUID.randomUUID().toString(),
        createTime = now, updateTime = now))
}

internal fun SessionTransaction.localNote(turnId: Long?, now: Long, text: String) {
    insert(SessionMessage(conversationId = state.id, turnId = turnId, seq = 0,
        role = "assistant", kind = "execution_result", status = "complete", content = text,
        createTime = now, updateTime = now))
}

internal fun pauseReason(reason: String) =
    if (reason.startsWith("已处理 ") && reason.contains("步")) "处理已暂停，继续后将从上一条结果恢复。" else reason

internal suspend fun TurnRepository.endPaused(tx: SessionTransaction, turn: SessionTurn): SessionTurn {
    // 只有用户主动关联的卡片才可以随停止回执展示，不能按最后一张卡猜测。
    val card = turn.params?.let { tx.state.referencedInteraction(it) }
    val text = when {
        card!=null -> "本次处理已结束，关联的内容仍待确认。"
        tx.state.pendingDrafts().isNotEmpty() -> "本次处理已结束。原有待确认内容仍保留，未提交。"
        else -> "本次处理已结束，已保存的记录保留。"
    }
    val note = JSONObject().put("role","assistant").put("content",text)
    if (card!=null) note.put("reviewEntry","link")
    return checkpointIn(tx,turn,"terminal",listOf(note),abort=true,replyTo=card)
}
