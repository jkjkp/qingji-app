package cn.jkp.qingji.ui.chat

import android.content.Context
import androidx.compose.material3.*
import androidx.compose.runtime.*
import cn.jkp.qingji.agent.AgentRuntime
import cn.jkp.qingji.data.conversation.isV3Question
import cn.jkp.qingji.data.conversation.isV3
import cn.jkp.qingji.data.conversation.retryOriginal
import cn.jkp.qingji.agent.TurnCoordinator
import cn.jkp.qingji.agent.interaction.InteractionOutcome
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.session.SessionInteraction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/** 同一屏幕上的发送、继续和卡片操作共享一个运行中的任务。 */
internal class ChatTurnActions(
    private val ctx: Context,
    private val agent: AgentRuntime,
    private val coordinator: TurnCoordinator,
    private val state: ChatStateHolder,
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
) {
    private var running by mutableStateOf<Job?>(null)
    val busy get() = running != null
    var diagnosticSession by mutableStateOf<String?>(null)

    fun stop() {
        running?.cancel()
        coordinator.stop()
    }

    fun endPause(turn: SessionTurn) = startTurn({}) {
        agent.repo.decidePause(turn, resume = false)
        null
    }

    fun resume(turn: SessionTurn, follow: () -> Unit) =
        startTurn(follow) { agent.repo.decidePause(turn, resume = true) }

    private fun startTurn(follow: () -> Unit, load: suspend () -> SessionTurn?) {
        if (running != null) return
        val job = scope.launch(start=CoroutineStart.LAZY) {
            state.error = ""
            try {
                val row = load() ?: return@launch
                follow()
                state.selected = row.conversationId
                if (row.status == "terminal" || row.detachedDraft) return@launch
                if (!state.explained && !ctx.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()) {
                    state.explained = true
                    android.widget.Toast.makeText(ctx,"通知未开启，切后台会暂停，返回后继续",android.widget.Toast.LENGTH_LONG).show()
                }
                coordinator.start(row) { emit -> agent.run(row.conversationId, row.id,emit) }
            } catch (e: CancellationException) { throw e }
            catch (e: cn.jkp.qingji.data.conversation.DraftConflict) { state.error = e.message.orEmpty() }
            catch (e: IllegalArgumentException) { state.error = e.message ?: "请检查输入" }
            catch (_: Exception) { state.error = "未能完成，请核对记录后重试" }
            finally { running = null }
        }
        running = job
        job.start()
    }

    // 已经键入的文本保留原引用，下一次发送须重新核对，避免改动落到别的草稿。
    private fun releaseEmptyReference(card: SessionInteraction) {
        val ref = state.reference ?: return
        if (ref.cid == card.conversationId && ref.id == card.id && state.draft.isBlank()) state.reference = null
    }

    private suspend fun decided(card: SessionInteraction, outcome: InteractionOutcome): SessionTurn? {
        if (outcome is InteractionOutcome.Failed) {
            state.error = outcome.reason
            return null
        }
        releaseEmptyReference(card)
        return if (outcome is InteractionOutcome.Continue) agent.repo.turn(outcome.conversationId, outcome.turnId) else null
    }

    fun forSession(
        cid: String, follow: () -> Unit, rememberPosition: () -> Unit,
        drafts: () -> List<ChatDraft> = { emptyList() },
    ): ChatActions {
        // 只有输入框提交消费显式引用，历史重试、建议追问等不能附带它。
        fun submit(text: String, composer: Boolean) {
            if (composer && text.trim()=="/诊断") {
                diagnosticSession = cid
                state.draft = ""
                return
            }
            val target = state.reference.takeIf { composer }
            startTurn(follow) {
                require(state.selected == cid) { "会话已变化" }
                val reference = target?.let {
                    requireNotNull(it.resolve(drafts())) { "内容已变化，请重新选择要修改的字段。" }
                }
                if (!agent.newConversationProtocol) coordinator.interruptForMessage(cid)
                val original = if (agent.newConversationProtocol) text else text.trim()
                agent.begin(original, cid.takeIf { it.isNotEmpty() }, reference,suggestion=!composer).also {
                    if (composer && state.draft == text && state.reference == target) {
                        state.draft = ""
                        state.reference = null
                    }
                    state.amountQuestion = null
                    if (agent.newConversationProtocol && coordinator.active.value?.first==it.conversationId)
                        coordinator.interruptForMessage(it.conversationId)
                    else coordinator.active.first { active -> active==null }
                }
            }
        }
        return ChatActions(
            send = { submit(it, false) },
            composeMessage = { submit(it, true) },
            retryOriginal = { turnId, original -> startTurn(follow) {
                require(cid.isNotEmpty() && state.selected==cid) { "会话已变化" }
                val failed = agent.repo.turn(cid,turnId)
                if (failed.isV3) agent.repo.retryOriginal(failed)
                else agent.begin(original,cid,suggestion=true)
            } },
            reference = { target ->
                if (state.selected == cid && target.cid == cid && target.resolve(drafts()) != null) {
                    state.amountQuestion = null
                    state.reference = target
                } else state.error = "内容已变化，请重新选择要修改的字段。"
            },
            review = { action -> startTurn(follow) { agent.review(cid,action) } },
            skip = { row -> startTurn(follow) {
                require(row.conversationId==cid && state.selected==cid) { "会话已变化" }
                if (row.isV3Question) {
                    agent.coordinator.skipQuestion(row)
                    agent.diagnostics.localAction(agent.repo,cid,row.turnId)
                } else agent.repo.skipQuestion(cid,row.id)
                state.amountQuestion = null
                null
            } },
            enterAmount = {
                state.amountQuestion = it
                state.amountFocusRequest++
            },
            // 原卡留在当前位置。贴底时由列表跟随新消息，回看历史时不强制跳到底部。
            confirm = { row, ids -> startTurn({}) {
                require(row.conversationId==cid) { "会话已变化" }
                decided(row, agent.coordinator.confirm(row, ids))
            } },
            cancel = { row -> startTurn({}) {
                require(row.conversationId==cid) { "会话已变化" }
                decided(row, agent.coordinator.cancel(row))
            } },
            respond = { row, text -> startTurn(follow) {
                require(row.conversationId==cid && state.selected==cid) { "会话已变化" }
                if (row.isV3Question) return@startTurn agent.beginOption(row,text)
                when (val outcome = agent.coordinator.respond(cid, row.id,text)) {
                    is InteractionOutcome.Answer -> agent.resume(outcome.conversationId,outcome.messageId)
                    is InteractionOutcome.Continue -> agent.repo.turn(outcome.conversationId, outcome.turnId)
                    else -> null
                }
            } },
            edit = { card, row, fields -> startTurn({}) {
                require(card.conversationId==cid) { "会话已变化" }
                agent.proposals.revise(card,row,fields)
                agent.diagnostics.localAction(agent.repo,cid,card.turnId)
                releaseEmptyReference(card)
                null
            } },
            restore = { card -> startTurn({}) {
                require(card.conversationId==cid) { "会话已变化" }
                agent.proposals.restoreDraft(card)
                null
            } },
            retry = { row -> startTurn({}) {
                when (val outcome = agent.coordinator.retry(cid, row.id)) {
                    is InteractionOutcome.Continue -> agent.repo.turn(outcome.conversationId, outcome.turnId)
                    is InteractionOutcome.Failed -> { state.error = outcome.reason; null }
                    else -> null
                }
            } },
            open = { k, id -> rememberPosition(); state.openDetail(k, id) },
            undo = { batch -> startTurn({}) {
                try {
                    agent.coordinator.undo(cid, batch, null)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    scope.launch { snackbar.showSnackbar("记录已变化或撤销已过期") }
                    return@startTurn null
                }
                val original=agent.proposals.byBatch(cid,batch).firstOrNull() ?: return@startTurn null
                agent.diagnostics.localAction(agent.repo,cid,original.turnId)
                val query=JSONObject(original.payload).optJSONObject("titleReview") ?: return@startTurn null
                val last = agent.repo.latest(cid).first()?.takeIf { it.id == original.turnId } ?: return@startTurn null
                agent.repo.recheckTitles(last, query)
            } },
        )
    }
}
