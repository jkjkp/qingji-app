package cn.jkp.qingji.agent

import cn.jkp.qingji.agent.loop.functionNames
import cn.jkp.qingji.agent.loop.describeRun
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.usesCurrentProtocol
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray

/** 仅在本次进程、选定会话中保留最近 12 个事件。自由文本及外部错误不进入缓冲。 */
internal class ConversationDiagnostics {
    private var selected: String? = null
    private val events = ArrayDeque<String>()
    @Synchronized fun select(cid: String?) {
        events.clear()
        selected = cid?.takeIf { it.isNotBlank() }
    }
    @Synchronized fun enabled(cid: String) = cid == selected
    @Synchronized fun snapshot(cid: String) = if (enabled(cid)) events.reversed() else emptyList()
    @Synchronized private fun add(cid: String, line: String) {
        if (!enabled(cid)) return
        if (events.size==12) events.removeFirst()
        events.addLast(line)
    }

    fun received(turn: SessionTurn, reference: Boolean) =
        trace(turn, "用户原话已存 · 显式引用 " + if (reference) "有" else "无")

    fun trace(turn: SessionTurn, event: String) = add(turn.conversationId, "运行 ${turn.id} · $event")

    /** 跳过、手改和撤销均可能不经过下一轮模型。只读操作完成后的原运行。 */
    suspend fun localAction(repo: TurnRepository, cid: String, turnId: Long?) {
        if (turnId==null || !enabled(cid)) return
        val row = try { repo.turn(cid,turnId) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { return }
        if (row.usesCurrentProtocol) repo.describeRun(row,::trace)
    }

    fun model(turn: SessionTurn, tools: JSONArray, result: Completion) {
        if (!enabled(turn.conversationId)) return
        // tools 来自本机注册表，返回的名称和调用参数由外部模型控制。
        val declared = tools.functionNames()
        val outcome = when (result) {
            is Completion.Failure -> "请求失败"
            is Completion.Success -> result.calls.take(10).joinToString { call ->
                call.name.takeIf { it in declared } ?: "未声明工具"
            }.ifBlank { "文本" }
        }
        trace(turn,"模型 · "+outcome+
            "\n可用工具 "+declared.joinToString().ifBlank { "无" })
    }

}
