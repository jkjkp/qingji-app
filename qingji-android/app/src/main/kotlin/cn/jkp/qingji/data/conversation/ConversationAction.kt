package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionMessage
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
