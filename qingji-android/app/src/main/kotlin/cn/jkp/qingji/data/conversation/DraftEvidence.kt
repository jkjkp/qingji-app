package cn.jkp.qingji.data.conversation

import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionState
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.idea.validateContent
import cn.jkp.qingji.domain.ledger.parseAmountFen
import java.time.LocalDateTime
import org.json.JSONObject

internal fun JSONObject.exactLong(key: String): Long {
    val n = opt(key)
    require(n is Long || n is Int) { "请提供有效的编号或版本。" }
    return (n as Number).toLong()
}

internal fun SessionState.proposalInput(turn: SessionTurn): SessionMessage? {
    val seq = JSONObject(turn.params ?: "{}").optLong("inputSeq")
    val input = turnInputs(turn).lastOrNull {
        it.turnId==turn.id && it.seq==seq && it.status=="complete"
    } ?: return null
    return bodies.read(listOf(input)).single()
}

/** 只校验来源身份。语义是否正确由模型判断，自动执行另需独立复核。 */
internal fun SessionState.fieldEvidence(
    args: JSONObject, input: SessionMessage, keys: Set<String>,
): JSONObject {
    val supplied = args.optJSONObject("fieldOrigins")
    require(!args.has("fieldOrigins") || supplied!=null) { "字段来源格式无效。" }
    val deferred = if (supplied==null) emptySet() else deferredInputTurns()
    val facts = JSONObject()
    supplied?.keys()?.forEach { key ->
        require(key in keys) { "来源引用了本次没有提供的字段。" }
        val item = requireNotNull(supplied.optJSONObject(key)) { "字段来源格式无效。" }
        val source = item.opt("source")
        require(source=="user" || source=="model" || source=="context") { "字段来源无效。" }
        require(item.keys().asSequence().all { it=="source" || it=="messageId" }) { "字段来源格式无效。" }
        val message = if (source=="model" && !item.has("messageId")) input else messages[item.exactLong("messageId")]
        require(message!=null && message.conversationId==id && message.role=="user" &&
            (message.kind=="message" || message.id==input.id && message.isOriginalInput(this)) && message.status=="complete" && message.seq<=input.seq && message.turnId !in deferred) {
            "字段引用的原话不存在或不属于当前请求。"
        }
        facts.put(key,JSONObject().put("source",source).put("messageId",message.id))
    }
    for (key in keys) if (!facts.has(key))
        facts.put(key,JSONObject().put("source","model").put("messageId",input.id))
    return facts
}

internal val taskFields = setOf("title","note","startDate","startTime","dueDate","dueTime",
    "startReminder","dueReminder","reminderPlan","repeatRule")
internal val draftFields = mapOf(
    "task" to taskFields, "entry" to setOf("category","amount","title","note","occurred","type","refund") + cn.jkp.qingji.domain.ledger.fxInputs,
    "category" to setOf("name"), "tag" to setOf("name"), "idea" to setOf("content","title","tags","occurred"),
)
internal val draftFlags = setOf("startReminder","dueReminder","refund","undone")

internal fun requireReminderChoice(keys: Set<String>) {
    require("reminderPlan" !in keys || keys.none { it=="startReminder" || it=="dueReminder" }) {
        "请在同一份提醒设置中列出所有需要的提醒。"
    }
}

/** 只接受已公开的操作字段。版本、来源及模型建议不能作为业务字段写入。 */
internal class DraftEvidence(
    state: SessionState, private val turn: SessionTurn, private val input: SessionMessage, private val call: ToolCallInput,
    private val args: JSONObject, private val review: Boolean,
) {
    private val explicit = args.opt("explicit")==true
    private var version = if (args.has("expectedVersion")) args.exactLong("expectedVersion") else null
    private val keys = args.keys().asSequence().toSet() - setOf("fieldOrigins","expectedVersion","explicit")
    private val fields = keys - setOf("kind","action")
    private val evidence = state.fieldEvidence(args,input,fields)
    init {
        require(!args.has("explicit") || args.opt("explicit") is Boolean)
        args.remove("fieldOrigins")
        args.remove("expectedVersion")
        args.remove("explicit")
        val kind = args.optString("kind")
        val records = setOf("entry","task","idea")
        val ok = when (call.name) {
            "propose_task","propose_entry","propose_idea" ->
                draftFields.getValue(call.name.removePrefix("propose_")).containsAll(keys)
            "propose_edit" -> {
                val changes = keys - setOf("id","kind")
                kind in records && "id" in keys && changes.isNotEmpty() &&
                    (draftFields.getValue(kind).containsAll(changes) || kind=="task" && "postponeTo" in changes &&
                        changes.all { it=="postponeTo" || it=="postponeTime" })
            }
            "propose_delete" -> kind in records && keys==setOf("id","kind")
            "complete_task" -> "id" in keys && keys.all { it in setOf("id","slot","undone") }
            "propose_label" -> keys==if (args.optString("action")=="rename") setOf("kind","action","name","newName")
                else setOf("kind","action","name")
            else -> false
        }
        require(ok) { "操作类型或字段无效。" }
        for (key in keys) when (key) {
            "id" -> require(args.exactLong(key)>0)
            in draftFlags -> require(args.opt(key) is Boolean)
            else -> require(args.opt(key) is String) { "字段格式无效。" }
        }
        requireReminderChoice(keys)
    }

    fun checkTarget(records: BusinessRecords, kind: String, id: Long?, before: JSONObject) {
        if (id==null) require(version==null) { "新增不能使用已有记录的版本。" }
        else {
            val actual = records.targetVersion(kind,id,before)
            if (review && version==null) version = actual
            require(version==actual) { "记录版本缺失或已改变，请重新查询。" }
        }
    }

    fun checkFields(kind: String, after: JSONObject) {
        after.remove("id")
        after.remove("kind")
        if (call.name=="propose_delete" || call.name=="propose_label") return
        if (kind=="entry") {
            if (after.has("amount")) parseAmountFen(after.getString("amount"))
            require(after.optString("type") in setOf("expense","income"))
        }
        if (kind=="idea") validateContent(after.getString("content"))
        if (kind=="entry" || kind=="idea") {
            if (after.has("occurred")) {
                val value = after.getString("occurred")
                require(value.length==16 && LocalDateTime.parse(value).toString()==value) { "发生时间需精确到分钟。" }
            } else if (!after.has("timestamp")) after.put("timestamp",input.createTime)
        }
    }

    fun attach(payload: JSONObject, id: Long?) {
        val before = payload.getJSONObject("before")
        val after = payload.getJSONObject("after")
        val facts = JSONObject()
        after.keys().forEach { key ->
            val from = when {
                key=="name" && args.has("newName") -> "newName"
                key=="timestamp" && args.has("occurred") -> "occurred"
                else -> key
            }
            val fact = when {
                evidence.has(from) -> evidence.getJSONObject(from)
                id!=null && before.has(key) && before.opt(key)?.toString()==after.opt(key)?.toString() ->
                    JSONObject().put("source","record").put("targetId",id).put("version",version)
                else -> JSONObject().put("source","default").put("messageId",input.id)
            }
            facts.put(key,fact)
        }
        payload.put("draftProtocol",JSONObject(turn.params!!).getInt("draftProtocol"))
            .put("targetVersion",version).put("sourceMessageId",input.id).put("fieldOrigins",facts)
            .put("operationOrigins",evidence).put("explicit",explicit)
    }
}
