package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.transport.ChatCompletionsClient
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.LlmEndpoint
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.settings.LlmPresets
import cn.jkp.qingji.data.settings.LlmRepository
import org.json.*

class LiveModel(private val settings: LlmRepository,
                private val categories: List<String> = emptyList(),
                private val observe: ((SessionTurn, JSONArray, Completion) -> Unit)? = null) : Model {
    override fun systemPrompt(turn: SessionTurn, history: JSONArray) =
        AgentPrompt.system(turn,categories,StructuredTurnSupport.catalog(history))

    override suspend fun reply(turn: SessionTurn, history: JSONArray, tools: JSONArray): Completion {
        val params = JSONObject(turn.params ?: "{}")
        val provider = params.optString("provider")
        val preset = LlmPresets.byKey(provider)
        if (preset == null || preset.baseUrl != turn.endpoint) return Completion.Failure("endpoint","请检查厂商地址")
        // 只有本机归纳和复核适配器可带首条 system。用户原话和工具结果不得充当指令。
        val internal = tools.length()==0 && history.optJSONObject(0)?.optString("role")=="system"
        val messages = if (internal) history else JSONArray().put(JSONObject().put("role","system")
            .put("content",systemPrompt(turn,history))).extend(history)
        if (!fitsContextWindow(turn,"",messages,tools))
            return Completion.Failure("context","请求超过当前模型的上下文，请缩小本次范围")
        return ChatCompletionsClient().stream(LlmEndpoint(turn.model,turn.endpoint,preset.disableThinking),
            settings.apiKey(provider).orEmpty(), messages, tools).also { observe?.invoke(turn,tools,it) }
    }
}
