package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.RenderOutcome
import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import org.json.*

internal class StructuredFinalizer(
    private val repo: TurnRepository, private val proposals: ProposalRepository?,
    private val delivery: DeliveryCheck, private val display: ((DisplayMessage,RenderCatalog?)->Unit)?,
) {
    /**
     * 展示工具收尾：单调用校验通过后交回展示层并结束本回合；与业务调用混用或校验失败时
     * 按原协议有序回填失败，不执行任何业务工具。
     */
    suspend fun finish(
        turn: SessionTurn,
        reply: Completion.Success,
        history: JSONArray,
        batch: MutableList<JSONObject>,
        scope: TurnScope,
        retried: Boolean, input: String, attempted: Boolean, evidence: ReadEvidence,
    ): SessionTurn? {
        fun receipt(call: ToolCall, content: String) = JSONObject()
            .put("role", "tool").put("tool_call_id", call.id).put("content", content)

        val single = reply.calls.singleOrNull()?.takeIf { it.name == StructuredTurnSupport.TOOL_NAME }
        if (single == null) {
            reply.calls.forEach { batch += receipt(it, """{"error":"展示调用不能与业务工具混用"}""") }
            return repo.checkpoint(turn, "terminal", batch, error = "展示调用与业务工具混用，本次操作未执行")
        }
        val catalog = StructuredTurnSupport.catalog(history)
        val outcome = StructuredTurnSupport.decode(single, catalog)
        if (outcome is RenderOutcome.Ready) {
            val snapshot = StructuredSnapshots.encode(single.arguments, catalog)
            val checked = checkedAnswer(input, StructuredSnapshots.forValidation(snapshot),
                proposals?.ofTurn(turn.conversationId,turn.id).orEmpty(),attempted,delivery,evidence,structured=true)
            if (checked != null) return repo.checkpoint(turn,"terminal",listOf(checked))
            display?.invoke(outcome.message, catalog)
            batch += receipt(single, JSONObject().put("displayed", true).toString())
            return repo.checkpoint(turn, "terminal", batch,
                snapshot = JSONObject(snapshot))
        }
        val message = outcome.userMessage()
        batch += receipt(single, JSONObject().put("error", message).toString())
        if (scope.standaloneTask) {
            val saved = proposals?.ofTurn(turn.conversationId, turn.id)?.singleOrNull()
            if (saved?.tool == "propose_task" && saved.status == "done" && saved.targetId != null) {
                batch += receipt(listOf(saved),delivery)
                return repo.checkpoint(turn, "terminal", batch)
            }
        }
        // 单个展示调用校验失败时回填错误回执再请求一次；本批没有业务调用，不重放写入。
        if (!retried) {
            repo.checkpoint(turn, "running", batch)
            return null
        }
        return repo.checkpoint(turn, "terminal", batch, error = message)
    }
}
