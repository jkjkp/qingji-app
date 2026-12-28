package cn.jkp.qingji.agent

import org.json.JSONObject

/** 已落盘的旧会话始终按当时的工具协议恢复。 */
internal fun legacyV2Params(provider: String, max: Long?, support: String): String =
    JSONObject(agentTurnParams(provider,max,support)).put("draftProtocol",2).toString()
