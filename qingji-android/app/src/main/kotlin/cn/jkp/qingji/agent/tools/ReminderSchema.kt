package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.domain.task.ReminderPlan
import org.json.JSONArray
import org.json.JSONObject

internal fun reminderSchema(): JSONObject {
    fun number(low: Int, high: Int) = JSONObject().put("type","integer").put("minimum",low).put("maximum",high)
    fun choice(vararg labels: String) = JSONObject().put("type","string").put("enum",JSONArray(labels.toList()))
    fun obj(required: String, fields: JSONObject) = JSONObject().put("type","object").put("additionalProperties",false)
        .put("required",JSONArray().put(required)).put("properties",fields)
    val point = obj("anchor",JSONObject()
        .put("anchor",choice("start","due","fixed"))
        .put("minutes",number(-525600,525600))
        .put("at",JSONObject().put("type","string"))
        .put("strength",choice("normal","important","strong")))
    return obj("items",JSONObject()
        .put("items",JSONObject().put("type","array").put("maxItems",32).put("items",point))
        .put("intervalMinutes",number(0,10080)).put("maxRepeats",number(1,30)))
        .put("description","完整替换提醒，空列表关闭。start/due 的 minutes 提前为负、延后为正。fixed 的 at 为 YYYY-MM-DDTHH:mm，与起止无关。intervalMinutes 为未完成时追加间隔，默认 0，maxRepeats 默认 3。")
}

internal fun reminderToolValue(value: Any): String {
    require(value is JSONObject || value is String)
    val plan = JSONObject(value.toString())
    require(plan.keys().asSequence().all { it in setOf("items","intervalMinutes","maxRepeats") })
    fun integer(v:Any?) = v == null || v is Int || v is Long
    require(integer(plan.opt("intervalMinutes")) && integer(plan.opt("maxRepeats")))
    val points = plan.getJSONArray("items")
    require(points.length() <= 32 && (points.length() > 0 || plan.optInt("intervalMinutes")==0))
    repeat(points.length()) {
        val item = points.getJSONObject(it)
        require(item.keys().asSequence().all { key -> when (key) {
            "anchor","at","strength" -> item.get(key) is String
            "minutes" -> integer(item.get(key))
            else -> false
        } })
    }
    return ReminderPlan.decode(plan.toString()).encode()
}
