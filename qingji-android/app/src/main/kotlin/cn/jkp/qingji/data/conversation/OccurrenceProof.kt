package cn.jkp.qingji.data.conversation

import org.json.JSONObject

/** 同一时刻可能被重复打卡，记录内容和本次写入身份必须一起匹配。缺记录与取消打卡不同。 */
internal data class OccurrenceProof(val taskId: Long, val slot: String, val mark: Mark?) {
    data class Mark(val rule: String, val completedAt: Long, val undone: Boolean, val generation: Long)

    val marked get() = mark?.undone==false

    fun json(): JSONObject = JSONObject().put("taskId",taskId).put("slot",slot).put("present",mark!=null)
        .put("rule",mark?.rule).put("completedAt",mark?.completedAt).put("undone",mark?.undone)
        .put("generation",mark?.generation)
}

/** 缺少旧字段可以走兼容路径；已提供但不完整的证据不能降级。 */
internal fun JSONObject.slotProof(key: String): OccurrenceProof? {
    if (!has(key)) return null
    val data = requireNotNull(optJSONObject(key))
    val present = requireNotNull(data.opt("present") as? Boolean)
    val slot = requireNotNull(data.opt("slot") as? String)
    require(data.length()==if (present) 7 else 3)
    val mark = if (!present) null else OccurrenceProof.Mark(
        requireNotNull(data.opt("rule") as? String),data.exactLong("completedAt"),
        requireNotNull(data.opt("undone") as? Boolean),data.exactLong("generation"),
    )
    return OccurrenceProof(data.exactLong("taskId"),slot,mark)
}
