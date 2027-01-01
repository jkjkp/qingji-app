package cn.jkp.qingji.agent

import androidx.room.withTransaction
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.BusinessRecords
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.time.TimeProvider
import org.json.JSONObject

/** 模拟工具调用方先查版本，保留显式传入的错误版本以测试校验。 */
internal suspend fun ToolCall.withTarget(db: QingjiDatabase, clock: TimeProvider): ToolCall {
    val args = JSONObject(arguments)
    val label = name=="propose_label" && args.optString("action")!="create"
    if (args.has("expectedVersion") || !label && !args.has("id")) return this
    val kind = args.optString("kind","task")
    val records = BusinessRecords(db,clock)
    val version = db.withTransaction {
        runCatching {
            val id = if (label) records.activeLabelId(kind,args.getString("name")) else args.getLong("id")
            records.targetVersion(kind,id,records.snapshot(kind,id))
        }.getOrNull()
    } ?: return this
    return copy(arguments=args.put("expectedVersion",version).toString())
}
