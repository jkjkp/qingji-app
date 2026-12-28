package cn.jkp.qingji.agent.interaction

import cn.jkp.qingji.data.conversation.InteractionRepository
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.interaction.ExecutionStatus
import cn.jkp.qingji.domain.interaction.InteractionAction
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

sealed interface InteractionOutcome {
    data class Continue(val conversationId: String, val turnId: Long) : InteractionOutcome
    data class Answer(val conversationId: String, val messageId: Long) : InteractionOutcome
    data class Failed(val reason: String, val retryable: Boolean) : InteractionOutcome
    data object AlreadyHandled : InteractionOutcome
    data object Completed : InteractionOutcome
}

class InteractionCoordinator(
    private val db: QingjiDatabase,
    private val clock: TimeProvider = SystemTimeProvider,
    private val proposals: ProposalRepository = ProposalRepository(db, clock),
) {
    private val interactions = InteractionRepository(db, clock)

    internal suspend fun answerQuestion(
        card: SessionInteraction, optionId: String, model: String, endpoint: String, params: String,
    ): SessionTurn = interactions.questions.answer(card, optionId, model, endpoint, params)

    internal suspend fun skipQuestion(card: SessionInteraction) = interactions.questions.skip(card)

    suspend fun confirm(card: SessionInteraction, selected: Set<Long>, source: String = "button") =
        execute(card.conversationId,card.id,InteractionAction.Confirm,selected,card.revision,null,source,card)

    suspend fun cancel(card: SessionInteraction, source: String = "button") =
        execute(card.conversationId,card.id,InteractionAction.Cancel,emptySet(),card.revision,null,source,card)

    suspend fun confirm(cid: String, interactionId: Long, selected: Set<Long>, revision: Int, source: String = "button") =
        execute(cid, interactionId, InteractionAction.Confirm, selected, revision, null, source)

    suspend fun cancel(cid: String, interactionId: Long, revision: Int, source: String = "button") =
        execute(cid, interactionId, InteractionAction.Cancel, emptySet(), revision, null, source)

    suspend fun respond(cid: String, interactionId: Long, answer: String, source: String = "button"): InteractionOutcome {
        val row = interactions.find(cid, interactionId) ?: return InteractionOutcome.AlreadyHandled
        if (interactions.pending(cid).any { it.blocking && it.id != row.id })
            return InteractionOutcome.Failed("请先处理上方的确认卡", false)
        return execute(cid, interactionId, InteractionAction.Respond, emptySet(), row.revision, answer, source)
    }

    suspend fun retry(cid: String, interactionId: Long): InteractionOutcome = guarded {
        val row = interactions.find(cid, interactionId) ?: return@guarded InteractionOutcome.AlreadyHandled
        if (row.executionStatus != ExecutionStatus.Failed) return@guarded InteractionOutcome.Completed
        val batch = row.batchId ?: return@guarded InteractionOutcome.Completed
        val keys = JSONObject(requireNotNull(row.response)).getJSONArray("selected")
        val selected = (0 until keys.length()).map { keys.getLong(it) }.toSet()
        InteractionOutcome.Continue(cid, proposals.resolve(cid, batch, selected).id)
    }

    private suspend fun execute(cid: String, id: Long, action: String, selected: Set<Long>, revision: Int,
                                answer: String?, source: String, expected: SessionInteraction? = null): InteractionOutcome = guarded {
        val done = interactions.decide(cid, id, action, selected, revision, answer, source, expected)
        val turnId = done.turnId
        if (action == InteractionAction.Respond && JSONObject(done.definition).optString("toolCallId").isEmpty()) {
            InteractionOutcome.Answer(cid, requireNotNull(done.responseMessageId))
        } else if (turnId != null) InteractionOutcome.Continue(cid, turnId)
        else InteractionOutcome.AlreadyHandled
    }

    private suspend fun guarded(block: suspend () -> InteractionOutcome) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e.message == "该交互已处理") InteractionOutcome.AlreadyHandled
        else InteractionOutcome.Failed(e.message ?: "操作未能完成", true)
    }

    suspend fun abandon(conversationId: String) = proposals.abandon(conversationId)
    suspend fun undo(cid: String, batchId: String, only: Long? = null) = proposals.undo(cid, batchId, only)
    suspend fun recover() = db.sessions.recover(clock)
}
