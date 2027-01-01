package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.Paused
import cn.jkp.qingji.data.conversation.prepareRun
import cn.jkp.qingji.agent.InterruptedByMessage
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.*
import org.json.*

fun interface Model {
    /** 与实际请求使用同一系统提示，给动态目录和类别留出空间后再填入旧消息。 */
    fun systemPrompt(turn: SessionTurn, history: JSONArray): String =
        AgentPrompt.system(turn,emptyList(),StructuredTurnSupport.catalog(history))
    suspend fun reply(turn: SessionTurn, history: JSONArray, tools: JSONArray): Completion
}

class TurnLoop(private val repo: TurnRepository, private val tools: ToolRegistry, private val model: Model,
               private val proposals: ProposalRepository? = null, private val clock: TimeProvider = SystemTimeProvider,
               private val fallback: Model? = null,
               private val delivery: suspend (Long,JSONObject) -> String = { _,_ -> "" },
               private val offline: Boolean = false,
               private val display: ((DisplayMessage, RenderCatalog?) -> Unit)? = null,
               private val trace: ((SessionTurn,String)->Unit)? = null,
               private val answerReview: Model? = null) {
    suspend fun run(cid: String, id: Long): SessionTurn = repo.runOnce(cid,id) {
        try {
            execute(cid,id)
        } catch (e: CancellationException) {
            if (e is Paused) throw e
            withContext(NonCancellable) {
                repo.interrupt(cid,id,e is InterruptedByMessage)
            }
            throw e
        }
    }

    private suspend fun execute(cid: String, id: Long): SessionTurn {
        val turn = repo.prepareRun(repo.turn(cid,id))
        if (turn.detachedDraft || turn.status=="terminal" || proposals?.waiting(cid,id)==true) return turn
        if (turn.status=="waiting_user" && turn.lastError==null) return turn
        val audit = JSONObject(turn.params ?: "{}").optJSONObject("localReview")
        if (audit!=null) return TitleReview(repo,tools,turn).review(audit.getJSONObject("query"))
        return ConversationLoop(repo,tools,model,proposals,clock,fallback,delivery,offline,display,trace,answerReview).run(turn)
    }
}
