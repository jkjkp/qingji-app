package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.domain.interaction.CURRENT_PROTOCOL
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.time.TimeProvider
import org.json.JSONObject

/** 由 SessionExecution 的 Room 事务调用，仅返回补写会话结果所需的业务字段。 */
internal class SessionBusiness(db: QingjiDatabase, clock: TimeProvider) {
    private val records = BusinessRecords(db, clock)

    suspend fun apply(row: SessionProposal): JSONObject {
        val payload = JSONObject(row.payload)
        val versioned = payload.checkedProtocol()==CURRENT_PROTOCOL
        val kind = requireNotNull(row.targetType)
        var id = row.targetId
        val result = JSONObject()
        if (id != null) {
            val current = records.snapshot(kind,id)
            records.verifyTargetVersion(kind,id,payload,current)
            check(current.toString()==payload.getJSONObject("before").toString()) { "记录已变化，请取消后重试" }
            if (row.tool=="propose_label" && versioned)
                require(records.labelUsage(kind,id)==payload.getInt("usage")) { "引用数量已变化，请核对后重新提议。" }
            if (row.tool=="complete_task" && versioned)
                require(records.uniqueTaskTitle(current)) { "有重名待办，请重新核实。" }
        }
        if (row.tool == "complete_task") {
            val taskId = requireNotNull(id)
            val before = payload.getJSONObject("before")
            val raw = before.optString("repeatRule")
            val after = payload.getJSONObject("after")
            val undone = after.optBoolean("undone")
            when {
                raw.isBlank() -> {
                    if (undone) require(before.has("completed")) else require(!before.has("completed"))
                    check(records.tasks.setCompleted(taskId, !undone))
                }
                RepeatRule.decode(raw).quota != null -> {
                    require(!undone)
                    check(records.tasks.quota(taskId, row.requestId))
                }
                else -> {
                    val slot = after.getString("slot")
                    val current = records.occurrence(taskId,slot)
                    payload.slotProof("slotBefore")?.let { expected ->
                        check(current==expected) { "打卡已变化，请重新核实。" }
                    }
                    require(undone==current.marked)
                    check(records.tasks.mark(taskId, slot, !undone))
                    result.put("slotBefore",current.json()).put("slotAfter",records.occurrence(taskId,slot).json())
                }
            }
            result.put("saved",records.snapshot(kind,taskId))
        } else if (row.tool == "propose_delete" ||
            (row.tool == "propose_label" && payload.optString("action") == "delete")) {
            result.put("token",records.delete(kind,requireNotNull(id)))
        }
        else {
            if (payload.has("titleReview")) {
                val title = payload.getJSONObject("after").getString("title").trim()
                require(kind=="entry" && title.isNotEmpty() && payload.getJSONObject("before").optString("title").isBlank())
                records.ledger.changeTitle(requireNotNull(id),title)
            } else if (kind == "task" && payload.optBoolean("postpone"))
                records.applySchedule(requireNotNull(id), payload.getJSONObject("after"), reviewed = versioned)
            else id = records.save(kind,id,payload.getJSONObject("after"))
            result.put("saved",records.snapshot(kind,id))
        }
        return result.put("id", requireNotNull(id))
    }

    suspend fun undo(row: SessionProposal) {
        val kind = requireNotNull(row.targetType)
        val id = requireNotNull(row.targetId)
        val p = JSONObject(row.payload)
        val labelAction = if (row.tool == "propose_label") p.optString("action") else ""
        if (row.tool == "propose_delete" || (row.tool == "propose_label" && labelAction == "delete")) {
            records.restore(kind,id,p.getLong("token"))
        } else {
            check(records.snapshot(kind,id).toString() == p.getJSONObject("saved").toString()) { "记录已变化，不能撤销" }
            when {
                kind=="entry" && p.has("titleReview") ->
                    records.ledger.changeTitle(id,p.getJSONObject("before").opt("title") as? String)
                kind == "task" && p.optBoolean("postpone") ->
                    records.applySchedule(id, p.getJSONObject("before"), reviewed = p.checkedProtocol()==CURRENT_PROTOCOL)
                row.tool == "propose_edit" || (row.tool == "propose_label" && labelAction == "rename") -> {
                    val before = p.getJSONObject("before")
                    records.save(kind,id,before)
                    if (kind=="task" && before.has("completed") && !p.getJSONObject("saved").has("completed"))
                        records.tasks.restoreCompletionTime(id,before.getLong("completed"))
                }
                row.tool == "complete_task" -> {
                    val rule = p.getJSONObject("before").optString("repeatRule")
                    val undone = p.getJSONObject("after").optBoolean("undone")
                    when {
                        rule.isBlank() -> records.tasks.restoreCompletionTime(id,
                            if (undone) p.getJSONObject("before").getLong("completed") else null)
                        RepeatRule.decode(rule).quota != null -> check(records.tasks.quota(id, row.requestId, true))
                        else -> records.restoreOccurrence(id,p.getJSONObject("after").getString("slot"),undone,
                            p.slotProof("slotBefore"),p.slotProof("slotAfter"),row.createTime)
                    }
                }
                else -> records.delete(kind,id)
            }
        }
    }
}
