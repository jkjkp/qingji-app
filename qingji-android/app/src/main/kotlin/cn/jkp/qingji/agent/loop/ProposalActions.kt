package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.tools.reminderToolValue
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.exactLong
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** 提案批次只在全部工具通过校验后进入仓库。读操作、选项、模型判断均不会生成用户点击。 */
internal class ProposalActions(
    private val tools: ToolRegistry, private val writes: ProposalRepository,
    private val model: Model, private val trace: ((SessionTurn,String)->Unit)?,
) {
    suspend fun reviewCard(turn: SessionTurn, call: ToolCall, owner: JSONObject, approved: Set<Long>) =
        writes.reviewCard(turn,call.input(),owner,approved)

    suspend fun place(
        turn: SessionTurn, reply: Completion.Success, batch: MutableList<JSONObject>, visible: Set<Long>,
        versions: ReadVersions, allowAuto: Boolean, remaining: Long,
        extra: Pair<cn.jkp.qingji.data.conversation.ToolCallInput,JSONObject>? = null,
    ): SessionTurn? {
        val calls = reply.calls
        require(calls.isNotEmpty() && calls.all { it.writes() } && calls.size<=50)
        val ids = hashSetOf<String>()
        var question: String? = null
        val audit = versions.audit
        val candidates = mutableMapOf<Long,JSONObject>()
        for (call in calls) {
            val args = call.checkedArguments()
            args.checkSources(visible)
            versions.requireExisting(call.name,args)
            val origins = args.remove("fieldOrigins")
            val version = args.remove("expectedVersion")
            val q = args.remove("question") as? String
            if (!q.isNullOrBlank() && question==null) question = q.trim().take(200)
            val normalized = call.copy(arguments=args.toString())
            require(ids.add(normalized.writeKey())) { "同批存在完全相同操作，请先核对是否重复。" }
            val result = tools.prepare(normalized).run()
            val draft = requireNotNull(result.optJSONObject("draft")) { "请核对必填字段、金额、日期和提醒格式。" }
            if (call.name=="propose_entry" || call.name=="propose_edit" && draft.optString("kind")=="entry")
                writes.prepareCurrency(turn,draft)
            draft.put("fieldOrigins",origins).put("expectedVersion",version)
            if (audit!=null && call.name=="propose_edit" && draft.optString("kind")=="entry" && draft.has("title")) {
                val items = audit.getJSONArray("items")
                for (i in 0 until items.length()) {
                    val item = items.getJSONObject(i)
                    if (item.optBoolean("missing_title") && item.getLong("id")==draft.getLong("id"))
                        candidates[item.getLong("id")] = item
                }
            }
            batch += call.result(result)
        }
        val review = audit?.takeIf { candidates.size==calls.size && calls.all {
            val keys = it.objectArgs().keys().asSequence().toSet()
            (keys - setOf("explicit","expectedVersion","fieldOrigins","question"))==setOf("id","kind","title")
        } }
        if (JSONObject(turn.params!!).has("titlePreview")) require(review!=null) {
            "预览只可为本页核实的缺失项填写标题。"
        }
        if (review!=null) batch[0].put("titleReview",review.auditDetails())
        val inputs = calls.map { it.input() }
        val candidate = if (allowAuto && review==null) writes.automaticCandidate(turn,inputs,batch,independentReview=true) else null
        val approved = candidate?.takeIf {
            withTimeoutOrNull(remaining) { model.independentlyReview(turn,it) } == true
        }
        trace?.invoke(turn,when {
            approved!=null -> "复核通过 · 待事务复查"
            candidate!=null -> "未通过复核"
            else -> "需要审阅 · ${calls.size} 项"
        })
        return writes.place(turn,inputs,batch,review=review?.getJSONObject("query"),
            candidates=candidates,question=question,autoReview=approved,extra=extra)
    }

    suspend fun change(turn: SessionTurn, call: ToolCall, owner: JSONObject, visible: Set<Long>): SessionTurn {
        val args = call.objectArgs()
        val feedback = args.remove("feedback") as? String
        owner.put("feedback",feedback?.take(300))
        suspend fun normalize(item: JSONObject) {
            item.expandClearSource()
            item.checkSources(visible)
            val set = item.optJSONObject("set")
            if (set != null && item.has("proposalId")) writes.prepareCurrency(turn,set,item.exactLong("proposalId"))
            set?.opt("reminderPlan")?.let { set.put("reminderPlan",reminderToolValue(it)) }
        }
        normalize(args)
        args.optJSONArray("changes")?.let { changes ->
            repeat(changes.length()) { normalize(changes.getJSONObject(it)) }
        }
        return writes.changeProposal(turn,call.input(),args,owner)
    }
}

/** 只展开模型明确指定的清空依据。单项内其他字段不继承。事务仍须确认是本轮手输消息。 */
private fun JSONObject.expandClearSource() {
    if (!has("clearSourceMessageId")) return
    val message = exactLong("clearSourceMessageId")
    val keys = getJSONArray("clear")
    require(message>0 && keys.length()>0) { "clearSourceMessageId 只能与非空 clear 一起使用。" }
    val origins = if (has("fieldOrigins")) getJSONObject("fieldOrigins") else JSONObject()
    repeat(keys.length()) { i ->
        val key = keys.getString(i)
        if (origins.has(key)) {
            val entry = origins.getJSONObject(key)
            require(entry.opt("source")=="user" && entry.exactLong("messageId")==message) { "清空依据与字段来源不一致。" }
        } else origins.put(key,JSONObject().put("source","user").put("messageId",message))
    }
    put("fieldOrigins",origins)
    remove("clearSourceMessageId")
}

/** 本地可以判定的来源冲突不送给语义复核。只返回本轮可选编号，不替模型自动指定来源。 */
internal fun Completion.Success.clearRejection(typed: List<Long>): JSONObject? {
    val call = calls.singleOrNull()?.takeIf { it.name=="update_proposal" } ?: return null
    val args = runCatching { call.objectArgs() }.getOrNull() ?: return null
    val items = args.optJSONArray("changes") ?: JSONArray().put(args)
    if (items.length() !in 1..50) return null
    repeat(items.length()) { i ->
        val item = items.optJSONObject(i) ?: return@repeat
        if (!item.has("clear") && !item.has("clearSourceMessageId")) return@repeat
        val valid = runCatching {
            item.expandClearSource()
            val keys = item.getJSONArray("clear")
            val origins = item.getJSONObject("fieldOrigins")
            keys.length()>0 && (0 until keys.length()).all { index ->
                val entry = origins.getJSONObject(keys.getString(index))
                entry.opt("source")=="user" && entry.exactLong("messageId") in typed
            }
        }.getOrDefault(false)
        if (!valid) {
            val reason = if (typed.isEmpty()) "本轮没有能作为清空依据的手输原话，请先提问核实。"
                else "清空依据缺失、冲突或不是本轮手输。重新提交完整修改，clear 非空时用同项 clearSourceMessageId 指明本轮纠正消息，fieldOrigins 不要重复列出清空键。"
            return rejected("invalid_arguments",reason).put("eligibleMessageIds",JSONArray(typed))
                .put("itemIndex",i)
        }
    }
    return null
}

internal fun JSONObject.auditDetails(): JSONObject = JSONObject()
    .put("query",getJSONObject("query")).put("version",getString("version"))
    .put("count",getLong("count")).put("missing",getLong("missing"))
    .put("items",getJSONArray("items")).put("refs",getJSONArray("refs"))
    .put("next",opt("result_handle")).put("page",opt("page"))
