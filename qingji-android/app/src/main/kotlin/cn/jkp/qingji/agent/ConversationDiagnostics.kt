package cn.jkp.qingji.agent

import cn.jkp.qingji.agent.loop.TurnPrompt
import cn.jkp.qingji.agent.loop.V3Prompt
import cn.jkp.qingji.agent.loop.describeV3
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.isV3
import cn.jkp.qingji.agent.loop.TurnIntent
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.PendingDraft
import cn.jkp.qingji.data.conversation.draftLabel
import cn.jkp.qingji.data.conversation.session.SessionTurn
import org.json.JSONArray
import org.json.JSONObject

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
        if (row.isV3) repo.describeV3(row,::trace)
    }

    fun input(cid: String, text: String, ref: DraftReference?) {
        if (!enabled(cid)) return
        val target = when {
            ref?.field!=null -> "引用"+draftLabel(ref.field)
            ref!=null -> "引用原卡"
            text.contains("草稿") -> "指明事项"
            else -> "按原话及上下文"
        }
        add(cid,"输入 · "+TurnIntent.of(text).purpose.name+" · "+target)
    }

    fun model(turn: SessionTurn, tools: JSONArray, result: Completion) {
        if (!enabled(turn.conversationId)) return
        // tools 来自本机注册表，返回的名称和调用参数由外部模型控制。
        val declared = TurnPrompt.names(tools)
        val outcome = when (result) {
            is Completion.Failure -> "请求失败"
            is Completion.Success -> result.calls.take(10).joinToString { call ->
                call.name.takeIf { it in declared } ?: "未声明工具"
            }.ifBlank { "文本" }
        }
        val version = if (turn.isV3) V3Prompt.VERSION else TurnPrompt.VERSION
        trace(turn,"模型 · "+version+" · "+outcome+
            "\n可用工具 "+declared.joinToString().ifBlank { "无" })
    }

    fun outcome(turn: SessionTurn, draft: PendingDraft?, feedback: String?) {
        if (!enabled(turn.conversationId)) return
        val reason = if (turn.isV3) "" else feedback.orEmpty()
        val status = when {
            turn.lastError!=null -> "请求中断"
            "已变化" in reason || "已更新，请" in reason -> "目标版本变化"
            "未变" in reason && Regex("时间|日期|早于|晚于").containsMatchIn(reason) -> "时间待核对"
            "未变" in reason -> "修改未生效"
            "未执行" in reason -> "操作受限"
            "请指明" in reason || "请选择" in reason -> "目标待明确"
            draft!=null -> "等待确认"
            turn.status=="waiting_user" -> "等待回答"
            else -> "回合结束"
        }
        val origins = draft?.rows?.singleOrNull()?.let { JSONObject(it.payload).optJSONObject("fieldOrigins") }
        val labels = origins?.keys()?.asSequence()?.mapNotNull { key ->
            val source = when (origins.optJSONObject(key)?.optString("source")) {
                "manual" -> "手改"
                "user" -> "原话"
                "context" -> "上下文"
                "default" -> "默认"
                "model" -> "推断"
                else -> return@mapNotNull null
            }
            draftLabel(key)+"·"+source
        }?.take(16)?.joinToString("  ").orEmpty()
        val version = draft?.card?.let { " · 原卡版本 "+it.revision }.orEmpty()
        trace(turn, (status+version+"\n"+labels).trimEnd())
    }
}
