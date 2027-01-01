package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.exactLong
import cn.jkp.qingji.data.conversation.session.SessionTurn
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONObject

internal suspend fun TurnRepository.calculateTime(
    turn: SessionTurn, args: JSONObject, visible: Set<Long>,
): JSONObject = inspectSession(turn.conversationId) { state ->
    require(args.keys().asSequence().all { it in setOf("messageId","date","time","days","minutes") })
    val id = args.exactLong("messageId")
    require(id in visible)
    val row = requireNotNull(state.messages[id])
    require(row.role=="user" && row.seq<=JSONObject(turn.params!!).getLong("inputSeq"))
    val zone = JSONObject(state.turns[row.turnId]?.params ?: "{}").optString("zone").ifBlank { ZoneId.systemDefault().id }
    val base = Instant.ofEpochMilli(row.createTime).atZone(ZoneId.of(zone)).toLocalDateTime()
    val start = if (args.has("date")) LocalDate.parse(args.getString("date")) else base.toLocalDate()
    val time = if (args.has("time")) LocalTime.parse(args.getString("time")) else base.toLocalTime()
    fun delta(key: String): Long {
        if (!args.has(key)) return 0
        return args.exactLong(key)
    }
    val value = start.atTime(time).withSecond(0).withNano(0).plusDays(delta("days")).plusMinutes(delta("minutes"))
    require(value.year in 1..9999)
    JSONObject().put("messageId",id).put("zone",zone).put("base",base.toString())
        .put("date",value.toLocalDate().toString()).put("time",value.toLocalTime().toString())
}
