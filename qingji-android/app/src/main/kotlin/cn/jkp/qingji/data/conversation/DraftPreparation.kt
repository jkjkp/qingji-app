package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.task.adoptReminderDeadline
import java.util.UUID
import org.json.JSONException
import org.json.JSONObject

internal fun Exception.invalidProposal() = this is IllegalArgumentException || this is JSONException ||
    this is java.time.DateTimeException || this is IndexOutOfBoundsException

/** 同一次准备只读同一会话快照。当前协议只验证结构化来源和参数，旧协议只用于恢复旧回合。 */
internal class DraftPreparation(
    private val records: BusinessRecords, private val state: SessionState, private val turn: SessionTurn, private val now: Long,
) {
    var questionId: Long? = null
    init { require(turn.usesCurrentProtocol) { "历史请求须先核实原始输入。" } }
    val original = requireNotNull(state.proposalInput(turn)) { "缺少请求原话。" }

    suspend fun prepare(
        call: ToolCallInput, args: JSONObject, index: Int, group: String, seen: MutableSet<String>,
        review: JSONObject? = null,
        candidates: Map<Long,JSONObject> = emptyMap(),
    ): SessionProposal {
        val sourceFacts = args.optJSONObject("fieldOrigins")
        val evidence = DraftEvidence(state,turn,original,call,args,review!=null)
        val kind = if (call.name == "complete_task") "task" else args.optString("kind",call.name.removePrefix("propose_"))
        val labelAction = if (call.name == "propose_label") args.getString("action") else ""
        val request = UUID.randomUUID().toString()
        val id = when {
            call.name == "propose_label" -> labelTarget(kind, labelAction, args)
            args.has("id") -> args.getLong("id")
            else -> null
        }
        val identity = if (id!=null) "$kind:$id" else call.name + args.toString()
        require(seen.add(identity))
        val before = id?.let { records.snapshot(kind,it) } ?: JSONObject()
        evidence.checkTarget(records,kind,id,before)
        if (review != null) {
            require(kind=="entry" && call.name=="propose_edit" && args.length()==3 && args.has("title"))
            val item = requireNotNull(candidates[id])
            require(before.optString("title").isBlank() && before.getLong("version")==item.getLong("version") &&
                before.optString("note")== (item.opt("note") as? String).orEmpty() &&
                before.getLong("timestamp")==item.getLong("occurred") &&
                before.getString("amount")==cn.jkp.qingji.domain.ledger.money(item.getLong("amount_fen")) &&
                before.getString("category")==item.getString("category") &&
                before.getString("type")==item.getString("type") && before.getBoolean("refund")==item.getBoolean("refund"))
        }
        val postpone = call.name == "propose_edit" && kind == "task" && args.has("postponeTo")
        val after = if (postpone) records.planPostpone(before, args)
            else if (call.name == "propose_label") labelAfter(kind, labelAction, args)
            else JSONObject(before.toString()).also { args.keys().forEach { key -> it.put(key,args.get(key)) } }
        evidence.checkFields(kind,after)
        val keys = args.keys().asSequence().toSet()
        if (kind == "entry" && call.name != "propose_delete" &&
            (id == null || keys.any { it in cn.jkp.qingji.domain.ledger.fxInputs || it == "amount" })) {
            val text = state.moneyEvidence(turn,sourceFacts,questionId)
            checkMoneySource(after,keys,text)
        }
        if ((call.name=="propose_edit" || call.name=="propose_task") && kind=="task" && !postpone)
            after.prepareTaskEdit(before,keys,emptyMap())
        if (call.name != "propose_delete" && call.name != "propose_label") records.normalize(kind,after,id?.let { before },keys)
        // 新建待办只有固定提醒、没有起止时，提醒时刻即待办时间；已有记录与确认前复核不改写。
        if (call.name == "propose_task" && kind == "task" && id == null) after.adoptReminderDeadline()
        var slotBefore: JSONObject? = null
        if (call.name == "complete_task") {
            require(records.uniqueTaskTitle(before)) { "有重名待办，请核实具体记录。" }
            val undone = after.optBoolean("undone")
            val rule = before.optString("repeatRule").takeIf { it.isNotBlank() }
                ?.let(RepeatRule::decode)
            if (rule == null) {
                if (undone) require(before.has("completed")) else require(!before.has("completed"))
            } else if (rule.quota == null) {
                val slot = after.getString("slot")
                require(slot in rule.slots(java.time.LocalDate.parse(slot.take(10))))
                val current = records.occurrence(requireNotNull(id), slot)
                slotBefore = current.json()
                require(undone==current.marked)
            } else {
                require(!undone)
            }
        }
        val payload = JSONObject().put("before",before).put("after",after).put("index",index+1)
        slotBefore?.let { payload.put("slotBefore",it) }
        evidence.attach(payload,id)
        if (review != null) payload.put("titleReview",review)
        if (postpone) payload.put("postpone", true)
        if (call.name == "propose_label") {
            payload.put("action",labelAction).put("usage",id?.let { records.labelUsage(kind,it) } ?: 0)
        }
        return SessionProposal(conversationId=turn.conversationId,turnId=turn.id,requestId=request,
            tool=call.name,targetType=kind,targetId=id,payload=payload.toString(),status="placed",
            batchId=group,createTime=now,updateTime=now)
    }

    /** 校验类别/标签目标并解析为待操作 id：新增返回 null，改名与删除解析现有有效项。 */
    private fun labelTarget(kind: String, action: String, args: JSONObject): Long? {
        require(kind == "category" || kind == "tag") { "标签类型无效" }
        val word = if (kind == "category") "类别" else "标签"
        return when (action) {
            "create" -> {
                val name = records.labelName(kind, args.getString("name"))
                require(!records.activeLabelExists(kind, name)) { "${word}已存在" }
                null
            }
            "delete" -> records.activeLabelId(kind, args.getString("name"))
            "rename" -> {
                val old = records.activeLabelId(kind, args.getString("name"))
                val next = records.labelName(kind, args.getString("newName"))
                require(next != records.labelName(kind, args.getString("name"))) { "新名称与原名称相同" }
                require(!records.labelNameTaken(kind, next, old)) { "已有同名${word}" }
                old
            }
            else -> throw IllegalArgumentException("操作无效")
        }
    }

    private fun labelAfter(kind: String, action: String, args: JSONObject): JSONObject = when (action) {
        "create" -> JSONObject().put("name", records.labelName(kind, args.getString("name")))
        "rename" -> JSONObject().put("name", records.labelName(kind, args.getString("newName")))
        else -> JSONObject()
    }

}
