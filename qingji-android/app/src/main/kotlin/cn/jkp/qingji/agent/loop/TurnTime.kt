package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.spokenTaskFields
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.json.JSONObject

internal fun SessionTurn.sentAt(): LocalDateTime {
    val name=JSONObject(params ?: "{}").optString("zone")
    val zone=if (name.isBlank()) ZoneId.systemDefault() else ZoneId.of(name)
    return Instant.ofEpochMilli(createTime).atZone(zone).toLocalDateTime()
}

/** 只有归一后的端点有原话依据时才标记为用户提供。提醒默认值由记录层标记。 */
internal fun taskOrigins(input: String, result: JSONObject, now: LocalDateTime): Map<String,String> {
    val task = JSONObject(result.getString("content")).optJSONObject("draft") ?: return emptyMap()
    val evidence = spokenTaskFields(input,now)
    return buildMap {
        if (task.has("reminderPlan")) put("reminderPlan",
            if (cn.jkp.qingji.domain.interaction.separateReminder(input)!=null) "user" else "model")
        for (edge in listOf("start","due")) {
            for (suffix in listOf("Date","Time","Reminder")) {
                val key = edge + suffix
                if (!task.has(key)) continue
                put(key,if (task.optString(key)==evidence[key]) "user" else "model")
            }
        }
    }
}
