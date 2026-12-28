package cn.jkp.qingji.data.conversation.session

import org.json.JSONObject
import java.util.UUID

internal fun sessionUuid(value: String): String {
    val uuid = UUID.fromString(value)
    require(uuid.version() == 4 && uuid.variant() == 2 && uuid.toString() == value) { "无效的会话或操作 ID" }
    return value
}

/** 逐字段固定磁盘协议，避免反射和混淆改变已有文件的键。 */
internal object SessionCodec {
    fun encode(event: SessionEvent, tx: String): JSONObject = with(event) {
        val json = JSONObject().put("txId", tx)
        when (this) {
            is Rename -> json.put("t", "rename")
                .put("title", title ?: JSONObject.NULL)
                .apply { if (provisional) put("provisional",true) }
                .put("updateTime", updateTime)
            is Touch -> json.put("t", "touch")
                .put("lastActiveTime", lastActiveTime)
                .put("updateTime", updateTime)
            is Compact -> json.put("t", "compact")
                .put("throughSeq", throughSeq)
            is IntentEvent -> json.put("t", "intent")
                .put("operationId", operationId)
                .put("kind", kind)
                .put("turnId", turnId ?: JSONObject.NULL)
                .put("request", request)
                .put("createTime", createTime)
            is Settled -> json.put("t", "settled")
                .put("operationId", operationId)
                .put("status", status)
                .put("resolvedTime", resolvedTime)
            is SessionMessage -> json.put("t", "msg")
                .put("id", id)
                .put("turnId", turnId ?: JSONObject.NULL)
                .put("seq", seq)
                .put("role", role)
                .put("kind", kind)
                .put("status", status)
                .put("toolCallId", toolCallId ?: JSONObject.NULL)
                .put("content", content ?: JSONObject.NULL)
                .put("payload", payload ?: JSONObject.NULL)
                .put("replyToMessageId", replyToMessageId ?: JSONObject.NULL)
                .put("interactionId", interactionId ?: JSONObject.NULL)
                .put("actionKey", actionKey ?: JSONObject.NULL)
                .put("isCompacted", isCompacted)
                .put("tokenEstimate", tokenEstimate ?: JSONObject.NULL)
                .put("createTime", createTime)
                .put("updateTime", updateTime)
            is SessionTurn -> json.put("t", "turn")
                .put("id", id)
                .put("status", status)
                .put("abortRequested", abortRequested)
                .put("roundCount", roundCount)
                .put("model", model)
                .put("endpoint", endpoint)
                .put("params", params ?: JSONObject.NULL)
                .put("tokenInput", tokenInput)
                .put("tokenOutput", tokenOutput)
                .put("noProgressSignature", noProgressSignature ?: JSONObject.NULL)
                .put("resumeMessageId", resumeMessageId ?: JSONObject.NULL)
                .put("checkpointSeq", checkpointSeq ?: JSONObject.NULL)
                .put("lastError", lastError ?: JSONObject.NULL)
                .put("createTime", createTime)
                .put("updateTime", updateTime)
            is SessionProposal -> json.put("t", "proposal")
                .put("id", id)
                .put("turnId", turnId ?: JSONObject.NULL)
                .put("requestId", requestId)
                .put("tool", tool)
                .put("targetType", targetType ?: JSONObject.NULL)
                .put("targetId", targetId ?: JSONObject.NULL)
                .put("payload", payload)
                .put("status", status)
                .put("batchId", batchId ?: JSONObject.NULL)
                .put("errorCode", errorCode ?: JSONObject.NULL)
                .put("resolvedTime", resolvedTime ?: JSONObject.NULL)
                .put("createTime", createTime)
                .put("updateTime", updateTime)
            is SessionInteraction -> json.put("t", "interaction")
                .put("id", id)
                .put("turnId", turnId ?: JSONObject.NULL)
                .put("messageId", messageId)
                .put("blockId", blockId)
                .put("type", type)
                .put("blocking", blocking)
                .put("decisionStatus", decisionStatus)
                .put("executionStatus", executionStatus)
                .put("revision", revision)
                .put("batchId", batchId ?: JSONObject.NULL)
                .put("definition", definition)
                .put("draft", draft ?: JSONObject.NULL)
                .put("response", response ?: JSONObject.NULL)
                .put("responseMessageId", responseMessageId ?: JSONObject.NULL)
                .put("responseKey", responseKey ?: JSONObject.NULL)
                .put("result", result ?: JSONObject.NULL)
                .put("errorCode", errorCode ?: JSONObject.NULL)
                .put("supersededBy", supersededBy ?: JSONObject.NULL)
                .put("createdTime", createdTime)
                .put("answeredTime", answeredTime ?: JSONObject.NULL)
                .put("resolvedTime", resolvedTime ?: JSONObject.NULL)
                .put("updatedTime", updatedTime)
        }
    }

    fun decode(id: String, json: JSONObject): SessionEvent = with(json) {
        when (getString("t")) {
            "rename" -> Rename(
                title = if (isNull("title")) null else getString("title"),
                provisional = optBoolean("provisional"),
                updateTime = getLong("updateTime"),
            )
            "touch" -> Touch(
                lastActiveTime = getLong("lastActiveTime"),
                updateTime = getLong("updateTime"),
            )
            "compact" -> Compact(
                throughSeq = getLong("throughSeq"),
            )
            "intent" -> IntentEvent(
                operationId = getString("operationId"),
                kind = getString("kind"),
                turnId = if (isNull("turnId")) null else getLong("turnId"),
                request = getString("request"),
                createTime = getLong("createTime"),
            )
            "settled" -> Settled(
                operationId = getString("operationId"),
                status = getString("status"),
                resolvedTime = getLong("resolvedTime"),
            )
            "msg" -> SessionMessage(
                id = getLong("id"),
                conversationId = id,
                turnId = if (isNull("turnId")) null else getLong("turnId"),
                seq = getLong("seq"),
                role = getString("role"),
                kind = getString("kind"),
                status = getString("status"),
                toolCallId = if (isNull("toolCallId")) null else getString("toolCallId"),
                content = if (isNull("content")) null else getString("content"),
                payload = if (isNull("payload")) null else getString("payload"),
                replyToMessageId = if (isNull("replyToMessageId")) null else getLong("replyToMessageId"),
                interactionId = if (isNull("interactionId")) null else getLong("interactionId"),
                actionKey = if (isNull("actionKey")) null else getString("actionKey"),
                isCompacted = getBoolean("isCompacted"),
                tokenEstimate = if (isNull("tokenEstimate")) null else getInt("tokenEstimate"),
                createTime = getLong("createTime"),
                updateTime = getLong("updateTime"),
            )
            "turn" -> SessionTurn(
                id = getLong("id"),
                conversationId = id,
                status = getString("status"),
                abortRequested = getBoolean("abortRequested"),
                roundCount = getInt("roundCount"),
                model = getString("model"),
                endpoint = getString("endpoint"),
                params = if (isNull("params")) null else getString("params"),
                tokenInput = getLong("tokenInput"),
                tokenOutput = getLong("tokenOutput"),
                noProgressSignature = if (isNull("noProgressSignature")) null else getString("noProgressSignature"),
                resumeMessageId = if (isNull("resumeMessageId")) null else getLong("resumeMessageId"),
                checkpointSeq = if (isNull("checkpointSeq")) null else getLong("checkpointSeq"),
                lastError = if (isNull("lastError")) null else getString("lastError"),
                createTime = getLong("createTime"),
                updateTime = getLong("updateTime"),
            )
            "proposal" -> SessionProposal(
                id = getLong("id"),
                conversationId = id,
                turnId = if (isNull("turnId")) null else getLong("turnId"),
                requestId = getString("requestId"),
                tool = getString("tool"),
                targetType = if (isNull("targetType")) null else getString("targetType"),
                targetId = if (isNull("targetId")) null else getLong("targetId"),
                payload = getString("payload"),
                status = getString("status"),
                batchId = if (isNull("batchId")) null else getString("batchId"),
                errorCode = if (isNull("errorCode")) null else getString("errorCode"),
                resolvedTime = if (isNull("resolvedTime")) null else getLong("resolvedTime"),
                createTime = getLong("createTime"),
                updateTime = getLong("updateTime"),
            )
            "interaction" -> SessionInteraction(
                id = getLong("id"),
                conversationId = id,
                turnId = if (isNull("turnId")) null else getLong("turnId"),
                messageId = getLong("messageId"),
                blockId = getString("blockId"),
                type = getString("type"),
                blocking = getBoolean("blocking"),
                decisionStatus = getString("decisionStatus"),
                executionStatus = getString("executionStatus"),
                revision = getInt("revision"),
                batchId = if (isNull("batchId")) null else getString("batchId"),
                definition = getString("definition"),
                draft = if (isNull("draft")) null else getString("draft"),
                response = if (isNull("response")) null else getString("response"),
                responseMessageId = if (isNull("responseMessageId")) null else getLong("responseMessageId"),
                responseKey = if (isNull("responseKey")) null else getString("responseKey"),
                result = if (isNull("result")) null else getString("result"),
                errorCode = if (isNull("errorCode")) null else getString("errorCode"),
                supersededBy = if (isNull("supersededBy")) null else getLong("supersededBy"),
                createdTime = getLong("createdTime"),
                answeredTime = if (isNull("answeredTime")) null else getLong("answeredTime"),
                resolvedTime = if (isNull("resolvedTime")) null else getLong("resolvedTime"),
                updatedTime = getLong("updatedTime"),
            )
            else -> error("未知的会话事件")
        }
    }
}
