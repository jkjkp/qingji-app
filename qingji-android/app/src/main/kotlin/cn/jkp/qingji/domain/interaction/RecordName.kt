package cn.jkp.qingji.domain.interaction

import org.json.JSONObject

/** 历史工具行可能只提供 title，显式 JSON null 不应变为字符串 "null"。 */
internal fun JSONObject.recordName(): String = sequenceOf("display_name","title","note","category")
    .mapNotNull { opt(it) as? String }.firstOrNull { it.isNotBlank() }.orEmpty()
