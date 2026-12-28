package cn.jkp.qingji.data.conversation.session

import androidx.room.Dao
import androidx.room.Query
import cn.jkp.qingji.data.conversation.AgentConversationEntity
import cn.jkp.qingji.data.conversation.AgentInteractionEntity
import cn.jkp.qingji.data.conversation.AgentMessageEntity
import cn.jkp.qingji.data.conversation.AgentProposalEntity
import cn.jkp.qingji.data.conversation.AgentTurnEntity

/** 只供首次搬迁使用。分批读取旧消息，避免一次查询创建整库的实体副本。 */
@Dao
interface SessionLegacyDao {
    @Query("SELECT * FROM agent_conversation ORDER BY id")
    suspend fun conversations(): List<AgentConversationEntity>

    @Query("SELECT * FROM agent_turn WHERE conversation_id=:id ORDER BY id")
    suspend fun turns(id: Long): List<AgentTurnEntity>

    @Query("SELECT * FROM agent_message WHERE conversation_id=:id AND seq > :after ORDER BY seq LIMIT 128")
    suspend fun messages(id: Long, after: Long): List<AgentMessageEntity>

    @Query("SELECT * FROM agent_proposal WHERE conversation_id=:id ORDER BY id")
    suspend fun proposals(id: Long): List<AgentProposalEntity>

    @Query("SELECT * FROM agent_interaction WHERE conversation_id=:id ORDER BY id")
    suspend fun interactions(id: Long): List<AgentInteractionEntity>

    @Query("""SELECT EXISTS (
        SELECT conversation_id FROM agent_message WHERE seq <= 0 OR conversation_id NOT IN (SELECT id FROM agent_conversation)
        UNION ALL SELECT conversation_id FROM agent_turn WHERE conversation_id NOT IN (SELECT id FROM agent_conversation)
        UNION ALL SELECT conversation_id FROM agent_interaction WHERE conversation_id NOT IN (SELECT id FROM agent_conversation)
        UNION ALL SELECT conversation_id FROM agent_proposal WHERE conversation_id NOT IN (SELECT id FROM agent_conversation)
    )""")
    suspend fun orphaned(): Boolean

    @Query("""SELECT coalesce(sum(350 + coalesce(length(CAST(content AS BLOB)), 0)
        + coalesce(length(CAST(payload AS BLOB)), 0)), 0) FROM agent_message WHERE conversation_id=:id""")
    suspend fun estimatedMessageBytes(id: Long): Long

    @Query("DELETE FROM agent_interaction") suspend fun clearInteractions()
    @Query("DELETE FROM agent_proposal") suspend fun clearProposals()
    @Query("DELETE FROM agent_message") suspend fun clearMessages()
    @Query("DELETE FROM agent_turn") suspend fun clearTurns()
    @Query("DELETE FROM agent_conversation") suspend fun clearConversations()
}

internal fun AgentTurnEntity.migrate(uuid: String) = SessionTurn(
    id = id,
    conversationId = uuid,
    status = status,
    abortRequested = abortRequested,
    roundCount = roundCount,
    model = model,
    endpoint = endpoint,
    params = params,
    tokenInput = tokenInput,
    tokenOutput = tokenOutput,
    noProgressSignature = noProgressSignature,
    checkpointSeq = checkpointSeq,
    lastError = lastError,
    createTime = createTime,
    updateTime = updateTime,
)

internal fun AgentMessageEntity.migrate(uuid: String) = SessionMessage(
    id = id,
    conversationId = uuid,
    turnId = turnId,
    seq = seq,
    role = role,
    kind = kind,
    status = status,
    toolCallId = toolCallId,
    content = content,
    payload = payload,
    replyToMessageId = replyToMessageId,
    interactionId = interactionId,
    actionKey = actionKey,
    isCompacted = isCompacted,
    tokenEstimate = tokenEstimate,
    createTime = createTime,
    updateTime = updateTime,
)

internal fun AgentProposalEntity.migrate(uuid: String) = SessionProposal(
    id = id,
    conversationId = uuid,
    turnId = turnId,
    requestId = requestId,
    tool = tool,
    targetType = targetType,
    targetId = targetId,
    payload = payload,
    status = status,
    batchId = batchId,
    errorCode = errorCode,
    resolvedTime = resolvedTime,
    createTime = createTime,
    updateTime = updateTime,
)

internal fun AgentInteractionEntity.migrate(uuid: String) = SessionInteraction(
    id = id,
    conversationId = uuid,
    turnId = turnId,
    messageId = messageId,
    blockId = blockId,
    type = type,
    blocking = blocking,
    decisionStatus = decisionStatus,
    executionStatus = executionStatus,
    revision = revision,
    batchId = batchId,
    definition = definition,
    draft = draft,
    response = response,
    responseMessageId = responseMessageId,
    responseKey = responseKey,
    result = result,
    errorCode = errorCode,
    supersededBy = supersededBy,
    createdTime = createdTime,
    answeredTime = answeredTime,
    resolvedTime = resolvedTime,
    updatedTime = updatedTime,
)
