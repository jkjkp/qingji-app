package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.interaction.DraftPatch
import cn.jkp.qingji.domain.interaction.ReminderAnswer
import cn.jkp.qingji.domain.interaction.clockText
import cn.jkp.qingji.domain.interaction.reminderAnswer
import cn.jkp.qingji.domain.interaction.reminderOnly
import cn.jkp.qingji.domain.interaction.separateReminder
import cn.jkp.qingji.domain.interaction.taskTimePatch
import java.time.LocalDateTime
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** 两个不同的时间条件不能塞进同一时刻。首次只保留原话中明确的事项和时间边界。 */
private fun initialTask(raw:String, now:LocalDateTime): JSONObject? {
    val pieces=raw.split('，',',','；',';').map { it.trim() }
    if (pieces.size !in 1..2 || Regex("每天|每周|每月|每年|周[一二三四五六日天]|星期|删除|取消|不去|不是|别|建议|修改|推迟|记录想法|备注|记账|如果|是否|[?？]").containsMatchIn(raw)) return null
    val title=pieces.first()
        .replace(Regex("^(请|帮我|新增|添加|创建|待办|今天|明天|后天|提醒我|[：: ])+"),"").trim()
    if (title.length !in 2..64 || clockText.containsMatchIn(title) ||
        Regex("日期|开始|截止|晚上|早上|下午|上午|之后|最早|提前|提醒|[。；;]").containsMatchIn(title)) return null
    val task=JSONObject().put("title",title).put("explicit",false)
    val time=taskTimePatch(raw.replace(" ",""),JSONObject(),now,null,creating=true)
    if (time?.question!=null) return null
    if (pieces.size==2 && (time==null || !clockText.containsMatchIn(pieces.last()) ||
        Regex("[^0-9一二两三四五六七八九十年月日今明后天上下早晚中午凌晨傍点分时半刻:：前最截止到以开始从才能再去拿取 -]").containsMatchIn(pieces.last())))
        return null
    time?.fields?.forEach { (key,value) -> task.put(key,value) }
    return task
}

private fun JSONObject.describe(now:LocalDateTime):String {
    val edge=if (optString("startDate").isNotBlank()) "start" else "due"
    val date=optString(edge+"Date")
    val day=when (date) {
        now.toLocalDate().toString() -> "今天"
        now.toLocalDate().plusDays(1).toString() -> "明天"
        else -> date
    }
    val time=optString(edge+"Time")
    val marker=if (time.isBlank()) "" else if (edge=="start") " $time 后" else " $time 前"
    return day+marker+getString("title")+"。"
}

/** 问句只携带原事项和已知条件。选项回填工具时、自由输入时都要重新核对原记录。 */
internal class ReminderDialog(
    private val repo:TurnRepository, private val proposals:ProposalRepository,
    private val turn:SessionTurn, private val now:LocalDateTime,
    private val place:suspend (String,JSONObject,JSONObject?,DraftPatch)->SessionTurn,
) {
    private suspend fun finish(text:String, state:JSONObject?=null) =
        repo.checkpoint(turn,"terminal",listOf(assistant(text).put("reminderQuestion",state)))

    suspend fun handle(
        input:String, metadata:JSONObject?, prior:Long?, answer:String?,
    ):SessionTurn? {
        val previous=metadata?.optJSONObject("reminderQuestion")
        if (turn.roundCount!=0 && previous==null) return null
        val text=answer ?: input
        val only=reminderOnly(text)
        val initial=separateReminder(text)
        if (previous==null && !only && initial==null) return null
        val intent=TurnIntent.of(text)
        if (initial!=null && (intent.purpose==Purpose.QUERY ||
                Regex("记账|支出|消费|收入|账目|想法|元钱").containsMatchIn(text))) return null
        if (previous!=null && !only && initial==null) {
            if (intent.purpose==Purpose.CANCEL || text in setOf("跳过","算了")) return finish("已取消，这次没有保存。")
            if (intent.standalone || intent.purpose==Purpose.OTHER && !Regex("提醒|开始|截止|时间|点钟|不改").containsMatchIn(text))
                return null
        }
        val question = if (initial==null) previous else null
        val newTask = if (initial!=null) initialTask(initial.first,now) else question?.optJSONObject("newTask")
        if (initial!=null && newTask==null)
            return null
        val source = if (newTask!=null) null else question?.optLong("sourceTurn")?.takeIf { it>0 }
            ?: metadata?.optLong("sourceTurn")?.takeIf { it>0 } ?: prior
        val existing=source?.let { proposals.ofTurn(turn.conversationId,it).singleOrNull() }
            ?.takeIf { it.targetType=="task" && it.targetId!=null && it.status=="done" && it.tool!="propose_delete" }
        val record=existing?.let { proposals.current(it) }
        if (newTask==null && record==null)
            return finish("想给哪项待办设置提醒？请告诉我事项和具体时间。")
        if (record!=null && JSONObject(requireNotNull(existing).payload).optJSONObject("saved")?.toString()!=record.toString())
            return finish("原待办已经变化，请重新核对后再设置提醒。")
        val task = newTask ?: requireNotNull(record)
        val info=if (initial!=null) task.describe(now) else ""
        // 日期只为后续提醒提供当天上下文。用户尚未说“截止”时不能生成第二个端点。
        val progress=if (initial!=null && task.has("dueDate") && !task.has("dueTime") &&
            !Regex("截止|截至|最晚|结束|之前|以前|交|提交").containsMatchIn(initial.first) &&
            !Regex("提前|延后|推迟|截止").containsMatchIn(initial.second))
            JSONObject().put("date",task.remove("dueDate")) else question?.optJSONObject("progress")
        val next=reminderAnswer(task,initial?.second ?: text,now,progress)
            ?: return finish("请说明提醒的日期和时刻，或希望提前、延后多久。",question)
        if (next.pending!=null) {
            val state=JSONObject().put("newTask",newTask).put("sourceTurn",source).put("progress",next.pending)
            if (next.options.isNotEmpty() && turn.captureId==null) return ask(next,state)
            return finish(info+next.question,state)
        }
        val args = newTask ?: JSONObject().put("kind","task").put("id",existing!!.targetId)
        for ((key,value) in next.fields) args.put(key,if (key.endsWith("Reminder")) value.toBooleanStrict() else value)
        args.put("explicit",false)
        return place(if (newTask!=null) "propose_task" else "propose_edit",args,record,DraftPatch(next.fields))
    }

    private suspend fun ask(next:ReminderAnswer, state:JSONObject): SessionTurn {
        val args=JSONObject().put("question",next.question).put("options",JSONArray(next.options))
        val call=ToolCall(UUID.randomUUID().toString(),"ask_user",args.toString())
        val message=Completion.Success("",listOf(call),"tool_calls").message().put("reminderQuestion",state)
        return proposals.ask(turn,call.input(),message) ?: finish(next.question,state)
    }
}
