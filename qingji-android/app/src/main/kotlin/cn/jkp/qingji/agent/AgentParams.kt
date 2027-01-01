package cn.jkp.qingji.agent

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import org.json.JSONObject

/**
 * 新回合默认参数。2026-12-13 用户要求直接切换：默认开启结构化展示，
 * 模型未返回合法展示时仍回退旧文字路径，不阻断普通对话。
 */
internal fun agentTurnParams(provider: String, maxContext: Long?, toolSupport: String): String = JSONObject()
    .put("provider", provider)
    .put("max", maxContext ?: 65536L)
    .put("support", toolSupport)
    .put("draftProtocol", CURRENT_PROTOCOL)
    .put("structured", true)
    .toString()
