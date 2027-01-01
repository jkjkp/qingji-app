package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.Compact
import cn.jkp.qingji.data.conversation.session.SessionMessage
import org.json.JSONObject

/** 仅用于构造旧的历史压缩事件，正式引擎不再写摘要。 */
internal suspend fun TurnRepository.summarize(id: String, through: Long, expectedLast: Long, content: String) = storage.change(id, clock) {
    check(state.lastSeq == expectedLast)
    record(Compact(through))
    val now = clock.nowMillis()
    val summary = JSONObject().put("role", "assistant").put("content", content)
    insert(SessionMessage(conversationId = id, seq = expectedLast + 1, role = "assistant", kind = "summary",
        status = "complete", content = content, payload = summary.toString(), createTime = now, updateTime = now))
}

/** 已存对话中的可见文本及工具配对。生产请求由 ConversationMemory 生成。 */
internal suspend fun TurnRepository.context(id: String) = storage.read(id) { state ->
    state.bodies.read(state.messages.values.filter {
        !it.isCompacted && state.turns[it.turnId]?.deferredCaptureId==null &&
            it.kind !in setOf("action_response","interaction_response","execution_result")
    })
}
