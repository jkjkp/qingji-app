package cn.jkp.qingji.data.conversation.session

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import org.json.JSONObject

/** 文件内的数字引用仅在 conversationId 对应的会话中有效。 */
sealed interface SessionEvent

data class Rename(val title: String?, val updateTime: Long, val provisional: Boolean = false) : SessionEvent
data class Touch(val lastActiveTime: Long, val updateTime: Long) : SessionEvent
data class Compact(val throughSeq: Long) : SessionEvent

/** request 是已冻结的请求 JSON 原文，重试时不重新序列化或分配操作键。 */
data class IntentEvent(
    val operationId: String,
    val kind: String,
    val turnId: Long?,
    val request: String,
    val createTime: Long,
) : SessionEvent

data class Settled(val operationId: String, val status: String, val resolvedTime: Long) : SessionEvent

data class SessionMessage(
    val id: Long = 0,
    val conversationId: String,
    val turnId: Long? = null,
    val seq: Long,
    val role: String,
    val kind: String,
    val status: String,
    val toolCallId: String? = null,
    val content: String? = null,
    val payload: String? = null,
    val replyToMessageId: Long? = null,
    val interactionId: Long? = null,
    val actionKey: String? = null,
    val isCompacted: Boolean = false,
    val tokenEstimate: Int? = null,
    val createTime: Long,
    val updateTime: Long,
) : SessionEvent

data class SessionTurn(
    val id: Long = 0,
    val conversationId: String,
    val status: String,
    val abortRequested: Boolean = false,
    val roundCount: Int = 0,
    val model: String,
    val endpoint: String,
    val params: String? = null,
    val tokenInput: Long = 0,
    val tokenOutput: Long = 0,
    val noProgressSignature: String? = null,
    val checkpointSeq: Long? = null,
    val resumeMessageId: Long? = null,
    val lastError: String? = null,
    val createTime: Long,
    val updateTime: Long,
) : SessionEvent {
    internal val captureId: Long?
        get() = JSONObject(params ?: "{}").optLong("capture").takeIf { it > 0 }

    // 已闭合工具调用的草稿和离线待归纳原文各自让出执行位置，仍可按原身份恢复。
    internal val deferredCaptureId = if (status == "waiting_user" && lastError != null &&
        (roundCount == 0 || deferredRead())) captureId else null

    private fun deferredRead(): Boolean {
        val values = params?.takeIf { it.contains("\"deferredRead\"") }?.let(::JSONObject) ?: return false
        return values.opt("draftProtocol")==CURRENT_PROTOCOL && values.opt("deferredRead")==true
    }
    val detachedDraft get() = status == "waiting_user" && lastError == null &&
        params?.contains("\"detachedBatch\"") == true && JSONObject(params).optString("detachedBatch").isNotEmpty()
    internal val active get() = status != "terminal" && deferredCaptureId == null && !detachedDraft
}

data class SessionProposal(
    val id: Long = 0,
    val conversationId: String,
    val turnId: Long? = null,
    val requestId: String,
    val tool: String,
    val targetType: String? = null,
    val targetId: Long? = null,
    val payload: String,
    val status: String,
    val batchId: String? = null,
    val errorCode: String? = null,
    val resolvedTime: Long? = null,
    val createTime: Long,
    val updateTime: Long,
) : SessionEvent

data class SessionInteraction(
    val id: Long = 0,
    val conversationId: String,
    val turnId: Long? = null,
    val messageId: Long,
    val blockId: String,
    val type: String,
    val blocking: Boolean,
    val decisionStatus: String,
    val executionStatus: String,
    val revision: Int = 1,
    val batchId: String? = null,
    val definition: String,
    val draft: String? = null,
    val response: String? = null,
    val responseMessageId: Long? = null,
    val responseKey: String? = null,
    val result: String? = null,
    val errorCode: String? = null,
    val supersededBy: Long? = null,
    val createdTime: Long,
    val answeredTime: Long? = null,
    val resolvedTime: Long? = null,
    val updatedTime: Long,
) : SessionEvent {
    val draftSuspended get() = batchId != null && definition.contains("\"suspended\"") &&
        JSONObject(definition).optBoolean("suspended")
}
