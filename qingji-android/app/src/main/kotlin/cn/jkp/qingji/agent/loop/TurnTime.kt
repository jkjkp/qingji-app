package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.session.SessionTurn
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.json.JSONObject

internal fun SessionTurn.sentAt(): LocalDateTime {
    val name=JSONObject(params ?: "{}").optString("zone")
    val zone=if (name.isBlank()) ZoneId.systemDefault() else ZoneId.of(name)
    return Instant.ofEpochMilli(createTime).atZone(zone).toLocalDateTime()
}
