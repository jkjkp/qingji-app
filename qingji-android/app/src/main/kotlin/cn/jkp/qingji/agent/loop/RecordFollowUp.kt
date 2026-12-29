package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.containsInternalReceipt

import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.ToolCallInput
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DraftPatch
import cn.jkp.qingji.domain.interaction.draftPatch
import cn.jkp.qingji.domain.interaction.isVerification
import cn.jkp.qingji.domain.interaction.simpleTime
import cn.jkp.qingji.domain.interaction.normalizeNewTask
import cn.jkp.qingji.domain.interaction.answerTime
import java.time.LocalDateTime
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** 仅沿紧邻的单条业务记录或本地核实回执追溯。模型正文不提供目标 ID。 */
internal class RecordFollowUp(
    private val repo: TurnRepository, private val proposals: ProposalRepository, private val tools: ToolRegistry,
    private val turn: SessionTurn, private val now: LocalDateTime,
    private val delivery: suspend (Long,JSONObject) -> String,
) {
    private suspend fun finish(message: JSONObject) = repo.checkpoint(turn,"terminal",listOf(message))

    suspend fun handle(rows: List<SessionMessage>, input: String, answer: String?): SessionTurn? {
        if (turn.resumeMessageId != null) return null
        // 自由回答的 replyTo 在确认后仍保留。已出过写入卡的回合不得重放该回答。
        if (turn.roundCount > 0 && proposals.ofTurn(turn.conversationId,turn.id).isNotEmpty()) return null
        val current = rows.filter { it.turnId == turn.id }
        val prior = rows.lastOrNull { it.turnId != turn.id && it.turnId != null }
        val question = if (answer != null) current.lastOrNull { it.role=="assistant" }
            else current.firstOrNull()?.replyToMessageId?.let { id -> rows.find { it.id==id } }
        val metadata = (question ?: prior)?.payload?.let { runCatching { JSONObject(it) }.getOrNull() }
        ReminderDialog(repo,proposals,turn,now,::place).handle(input,metadata,prior?.turnId,answer)?.let { return it }
        if (turn.captureId!=null) return null
        val ask = question != null && metadata?.has("localTime")==true
        if (turn.roundCount > 0 && !ask) return null
        val text = if (ask) answer ?: input else input
        if (ask && metadata.has("newTask")) {
            if (isVerification(text)) return finish(assistant("还在等待选择时间，尚未添加待办。"))
            val raw = answerTime(text,metadata.opt("period") as? String,metadata.getString("localTime"))
            val patch = draftPatch("task",JSONObject(),raw,now,metadata.opt("period") as? String) ?: return null
            val draft = metadata.getJSONObject("newTask")
            if (patch.question != null) return clarify(patch,null,raw,draft)
            applyTime(draft,patch)
            draft.put("explicit",false)
            return place("propose_task",draft,null,patch)
        }
        val intent = TurnIntent.of(text)
        if (!ask && (intent.standalone || intent.purpose==Purpose.SUGGEST ||
                JSONObject(turn.params ?: "{}").has("draftTarget"))) return null
        if (intent.purpose==Purpose.QUESTION) {
            val previous = prior?.turnId?.let { proposals.ofTurn(turn.conversationId,it) }.orEmpty()
            if (previous.isNotEmpty()) return finish(receipt(previous,delivery))
            if (prior?.content?.containsInternalReceipt()==true)
                return finish(assistant(cn.jkp.qingji.domain.interaction.UNVERIFIED_REPLY))
            return null
        }
        val verify = intent.purpose==Purpose.VERIFY
        val source = metadata?.optLong("sourceTurn")?.takeIf { it > 0 } ?: prior?.turnId
        val targets = source?.let { proposals.ofTurn(turn.conversationId,it) }.orEmpty()
        val row = targets.singleOrNull()
        val kind = row?.targetType
        val id = row?.targetId
        if (row == null || id == null || row.status != "done" || row.tool == "propose_delete" ||
            kind !in setOf("task","entry","idea")) {
            if (verify) return finish(assistant(when {
                row?.status=="undone" -> "这次操作已撤销。"
                row?.status=="cancelled" || row?.status=="superseded" -> "上次操作没有执行。"
                else -> "要核实哪条记录？请告诉我名称或内容。"
            }))
            return null
        }
        val payload = JSONObject(row.payload)
        val snapshot = payload.optJSONObject("saved") ?: return null
        val hint = if (ask) metadata.opt("period") as? String else payload.opt("period") as? String
        val normalized = if (ask) answerTime(text, hint, metadata.optString("localTime")) else text
        val patch = if (verify) null else draftPatch(requireNotNull(kind),snapshot,normalized,now,hint) ?: return null
        val record = proposals.current(row) ?: return finish(assistant("找不到原记录，可能已删除。请重新选择。"))
        if (verify) {
            val status = if (kind=="task") delivery(id,record) else ""
            return finish(assistant("当前记录为${describeRecord(kind,record)}。$status").link(row)
                .apply { if (status.isNotBlank()) put("delivery",status) })
        }
        if (snapshot.toString()!=record.toString()) return finish(assistant("记录已变化，请查看详情后重新指定要改的内容。").link(row))
        requireNotNull(patch)
        if (patch.question != null) {
            if (patch.options.size >= 2) return clarify(patch,source!!,normalized)
            return finish(assistant(patch.question).link(row))
        }
        val args = JSONObject().put("kind",kind).put("id",id)
        patch.fields.forEach { (key,value) -> args.put(key, if (key.endsWith("Reminder")) value.toBooleanStrict() else value) }
        return place("propose_edit",args,record,patch)
    }

    /** 模型负责提取事项，明确的时段与时刻取自用户，缺失时刻时不采用模型猜测。 */
    suspend fun checkTime(input: String, result: JSONObject, period: String?): SessionTurn? {
        val parsed = JSONObject(result.getString("content"))
        val draft = parsed.optJSONObject("draft") ?: return null
        if (JSONObject(turn.params ?: "{}").optInt("draftProtocol")==2) {
            val issue = cn.jkp.qingji.domain.interaction.normalizeTaskTime(input,draft,now)
            if (issue?.question!=null) {
                if (issue.reminderProgress!=null) {
                    val state = JSONObject().put("newTask",draft).put("progress",JSONObject(issue.reminderProgress))
                    return finish(assistant(issue.question).put("reminderQuestion",state))
                }
                return clarify(issue,null,simpleTime(input) ?: input,draft)
            }
            result.put("content",parsed.toString())
            return null
        }
        if (draft.optString("repeatRule").isNotBlank()) return null
        normalizeNewTask(input,draft,now)
        val intent = simpleTime(input)
        if (period != null) {
            listOf("dueTime","startTime","dueReminder","startReminder").forEach(draft::remove)
            if (draft.has("dueDate")) draft.put("dueDate",period.substringBefore(" "))
            if (draft.has("startDate")) draft.put("startDate",period.substringBefore(" "))
        }
        if (intent != null) {
            val patch = draftPatch("task",JSONObject(),intent,now)
            if (patch?.question != null) return clarify(patch,null,intent,draft)
            if (patch!=null) applyTime(draft,patch)
        }
        result.put("content",parsed.toString())
        return null
    }

    private fun applyTime(draft: JSONObject, patch: DraftPatch) {
        val start = draft.optString("startDate").isNotBlank() && draft.optString("dueDate").isBlank()
        patch.fields.forEach { (key,value) ->
            draft.put(if (start) key.replace("due","start") else key,
                if (key.endsWith("Reminder")) value.toBooleanStrict() else value)
        }
    }

    private suspend fun place(tool: String, args: JSONObject, record: JSONObject?, patch: DraftPatch): SessionTurn {
        if (args.opt("reminderPlan") is String) args.put("reminderPlan",JSONObject(args.getString("reminderPlan")))
        val call = ToolCall(UUID.randomUUID().toString(),tool,args.toString())
        val draft = tools.prepare(call).run()
        val message = Completion.Success("",listOf(call),"tool_calls").message()
        val batch = listOf(message,JSONObject().put("role","tool").put("tool_call_id",call.id).put("content",draft.toString()))
        return proposals.place(turn,listOf(call.input()),batch,patch.hint,record)
            ?: finish(assistant("请检查原记录、时间或类别。这次没有保存更改。"))
    }

    private suspend fun clarify(patch: DraftPatch, source: Long?, text: String, task: JSONObject? = null): SessionTurn {
        if (patch.options.size < 2) return finish(assistant(requireNotNull(patch.question)).put("sourceTurn",source))
        val args = JSONObject().put("question",patch.question).put("options",JSONArray(patch.options))
        val call = ToolCall(UUID.randomUUID().toString(),"ask_user",args.toString())
        val message = Completion.Success("",listOf(call),"tool_calls").message()
            .put("sourceTurn",source).put("newTask",task).put("localTime",text).put("period",patch.hint)
        return proposals.ask(turn,call.input(),message) ?: finish(assistant(requireNotNull(patch.question)))
    }
}

internal fun ToolCall.input() = ToolCallInput(id,name,arguments)
