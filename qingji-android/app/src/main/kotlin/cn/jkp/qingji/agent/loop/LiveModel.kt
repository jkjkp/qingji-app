package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.transport.ChatCompletionsClient
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.LlmEndpoint
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.isV3
import cn.jkp.qingji.data.settings.LlmPresets
import cn.jkp.qingji.data.settings.LlmRepository
import org.json.*

class LiveModel(private val settings: LlmRepository,
                private val categories: List<String> = emptyList(),
                private val observe: ((SessionTurn, JSONArray, Completion) -> Unit)? = null) : Model {
    override fun v3System(turn: SessionTurn, history: JSONArray) =
        V3Prompt.system(turn,categories,StructuredTurnSupport.catalog(history))

    override suspend fun reply(turn: SessionTurn, history: JSONArray, tools: JSONArray): Completion {
        val params = JSONObject(turn.params ?: "{}")
        val provider = params.optString("provider")
        val preset = LlmPresets.byKey(provider)
        if (preset == null || preset.baseUrl != turn.endpoint) return Completion.Failure("endpoint","请检查厂商地址")
        if (turn.isV3) {
            // 只有本机归纳和复核适配器可带首条 system。用户原话和工具结果不得充当指令。
            val internal = tools.length()==0 && history.optJSONObject(0)?.optString("role")=="system"
            val messages = if (internal) history else JSONArray().put(JSONObject().put("role","system")
                .put("content",v3System(turn,history))).extend(history)
            if (!v3FitsWindow(turn,"",messages,tools))
                return Completion.Failure("context","请求超过当前模型的上下文，请缩小本次范围")
            return ChatCompletionsClient().stream(LlmEndpoint(turn.model,turn.endpoint,preset.disableThinking),
                settings.apiKey(provider).orEmpty(), messages, tools).also { observe?.invoke(turn,tools,it) }
        }
        // 显式开启的回合都使用展示契约：有工具结果时按目录绑定，没有目录时只允许自由文字与静态块。
        val repair = turn.noProgressSignature==REPAIR_WRITE && turn.roundCount==0
        val taskOnly = tools.length()==1 && tools.getJSONObject(0).getJSONObject("function").optString("name")=="propose_task"
        val structured = params.optBoolean("structured") && !repair && !taskOnly && !params.has("draftTarget") && tools.length()>0
        val catalog = if (structured) StructuredTurnSupport.catalog(history) else null
        val displayRule = when {
            repair -> "上一条回复没有产生提案。只针对本轮用户原话调用唯一提供的新增工具一次，不要回答正文或声称成功。"
            taskOnly -> "本轮是单条待办，直接调用 propose_task 提议。仅采用有依据的时刻。"
            !structured -> ""
            catalog != null -> "已有可展示的数据。目录只代表可展示，不能证明核实完成。回答时按展示契约调用一次 render_message，不要重复铺开卡片内容。\n"
            else -> "需要查记录或写入时先调用对应业务工具，不要和它们同批调用 render_message；业务完成后再用 render_message 展示，纯解释直接调用它，不要输出 Markdown 或代码围栏。\n"
        }
        val system = TurnPrompt.compose(turn,tools,categories,displayRule +
            (if (structured) StructuredTurnSupport.prompt(catalog) else ""))
        val messages = JSONArray().put(JSONObject().put("role","system").put("content", system))
        repeat(history.length()) { messages.put(history.get(it)) }
        val requestTools = if (structured) JSONArray(tools.toString()).put(StructuredTurnSupport.tool(catalog))
        else tools
        return ChatCompletionsClient().stream(LlmEndpoint(turn.model,turn.endpoint,preset.disableThinking),
            settings.apiKey(provider).orEmpty(), messages, requestTools).also { observe?.invoke(turn,requestTools,it) }
    }
}
