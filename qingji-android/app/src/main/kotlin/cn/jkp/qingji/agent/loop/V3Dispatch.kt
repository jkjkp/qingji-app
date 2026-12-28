package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.RenderOutcome
import cn.jkp.qingji.agent.structured.StructuredSnapshots
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.tools.Prepared
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.QuestionDefinition
import cn.jkp.qingji.data.conversation.QuestionResponse
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.checkQuestionResponse
import cn.jkp.qingji.data.conversation.presentQuestion
import cn.jkp.qingji.data.conversation.withQuestionResponse
import cn.jkp.qingji.data.conversation.session.SessionTurn
import java.time.DateTimeException
import org.json.JSONException
import org.json.JSONObject

internal class V3Dispatch(
    private val repo: TurnRepository, private val tools: ToolRegistry, private val memory: V3Context,
    private val actions: V3Actions?, private val display: ((DisplayMessage,RenderCatalog?)->Unit)?,
    private val trace: ((SessionTurn,String)->Unit)?,
) {
    val versions = ReadVersions()
    private val special = setOf("update_proposal","cancel_proposal","ask_user","resolve_question",StructuredTurnSupport.TOOL_NAME)

    /** 拒绝整批非法调用，给每个已声明的调用配对反馈，不能将局部成功当成整批保存。 */
    suspend fun perform(
        turn: SessionTurn, reply: Completion.Success, batch: MutableList<JSONObject>, names: Set<String>,
        catalog: RenderCatalog?, allowAuto: Boolean, remaining: Long,
    ): SessionTurn? {
        val raw = reply.calls
        val owner = batch.first()
        val reason = try {
            require(raw.all { it.name in names }) { "本轮不提供该能力，请使用已声明工具。" }
            require(raw.size==1 || raw.none { it.name in special }) { "提问、展示或修改未保存内容需各自单独调用。" }
            require(raw.none { it.writes() } || raw.all { it.writes() }) { "读写需分开，先核实，再提议操作。" }
            val relations = mutableSetOf<QuestionResponse>()
            val calls = raw.map { call ->
                val args = call.checkedArguments()
                require(!args.has("chooseFromInteractionId")) {
                    "请单独调用 ask_user，以 chooseFromInteractionId 指定完整可见、可区分且同类的 2 至 3 个未保存项目所在卡，勿混用 options。无法核实时直接提问。"
                }
                if (call.name=="resolve_question") relations += QuestionResponse.read(args)
                else if (args.has("responseTo")) {
                    relations += QuestionResponse.read(requireNotNull(args.remove("responseTo") as? JSONObject))
                }
                call.copy(arguments=args.toString())
            }
            require(relations.size<=1) { "一次只关联一个问题。" }
            val link = relations.singleOrNull()
            if (link!=null) {
                repo.inspectSession(turn.conversationId) { it.checkQuestionResponse(turn,link) }
                owner.withQuestionResponse(link)
            }
            val call = calls.first()
            when {
                call.writes() -> return requireNotNull(actions).place(turn,reply.copy(calls=calls),batch,
                    memory.visibleUserIds,versions,allowAuto && link==null,remaining)
                    .also { if (it==null) owner.withQuestionResponse(null) }
                call.name in setOf("update_proposal","cancel_proposal") ->
                    return requireNotNull(actions).change(turn,call,owner,memory.visibleUserIds)
                call.name=="ask_user" -> {
                    val args = call.objectArgs()
                    require(QuestionDefinition.basisMessageIds(args).all { it in memory.visibleUserIds }) {
                        "问题依据必须来自本次可见的用户原话。"
                    }
                    if (args.has("display")) {
                        require(StructuredTurnSupport.TOOL_NAME in names) { "当前不支持附加展示，请直接提问。" }
                        val content = requireNotNull(args.remove("display") as? JSONObject)
                        owner.put("questionDisplay",snapshot(call.copy(arguments=content.toString()),catalog).first)
                    }
                    if (reply.text.trim()!=args.optString("question"))
                        owner.put("content",reply.text.trim())
                    val question = call.copy(arguments=args.toString())
                    val result = repo.presentQuestion(turn,question.input(),owner)
                    trace?.invoke(turn,"展示问题 · 已闭合工具调用 · 尚未保存")
                    return result
                }
                call.name==StructuredTurnSupport.TOOL_NAME -> {
                    val (encoded,message) = snapshot(call,catalog)
                    batch += call.result(JSONObject().put("displayed",true))
                    val end = repo.checkpoint(turn,"terminal",batch,snapshot=encoded)
                    display?.invoke(message,catalog)
                    return end
                }
                else -> {
                    for (read in calls) {
                        val value = when {
                            read.name=="resolve_question" -> JSONObject().put("status","linked").put("saved",false)
                            read.name=="calculate_time" -> repo.calculateTime(turn,read.objectArgs(),memory.visibleUserIds)
                            memory.accepts(read.name) -> memory.tools.prepare(read).runRead()
                            else -> tools.prepare(read).runRead()
                        }
                        versions.remember(read.name,value)
                        if (value.has("coverage")) {
                            val coverage = value.optString("coverage").takeIf { it in setOf("complete","summary","page","stale") }
                            val count = when {
                                value.has("count_at_least") -> " · 至少 ${value.optLong("count_at_least")} 项"
                                value.has("count") -> " · 数量 ${value.optLong("count")}"
                                value.has("items") -> " · 本页 ${value.optJSONArray("items")?.length() ?: 0} 项"
                                else -> ""
                            }
                            trace?.invoke(turn,"读取 · " + (coverage ?: "部分") + count)
                        }
                        if (value.has("error")) {
                            value.put("saved",false).put("status","rejected")
                            if (!value.has("code")) value.put("code","invalid_request")
                        }
                        batch += read.result(value)
                    }
                    return null
                }
            }
        } catch (bad: IllegalArgumentException) {
            bad.message?.takeIf { it.length<=180 && it.any { c -> c in '一'..'龥' } } ?: "字段、目标或版本无效，请核实后重试。"
        } catch (_: JSONException) {
            "工具参数不符合声明，请核实 JSON 类型、必填字段和格式。"
        } catch (_: DateTimeException) {
            "日期或时刻无效，请核实。"
        } catch (_: ArithmeticException) {
            "超出允许的计算范围。"
        }
        batch.clear()
        batch += reply.message().put("content","")
        raw.forEach { batch += it.result(rejected("invalid_arguments",reason)) }
        return null
    }

    /** 仅捕获读工具的存储异常。事务、用户取消及程序错误仍按原路径上抛。 */
    private suspend fun Prepared.runRead(): JSONObject {
        val value = try {
            run()
        } catch (_: java.io.IOException) {
            return failedRead()
        } catch (_: android.database.sqlite.SQLiteException) {
            return failedRead()
        }
        if (this is Prepared.Ready && value.has("error") && !value.has("code")) {
            if (value.optString("coverage")=="stale") value.put("code","stale_read")
            else return failedRead()
        }
        return value
    }

    private fun failedRead() = rejected("read_failed","读取失败，无法核实记录。请勿推断记录不存在。")

    private fun snapshot(call: ToolCall, catalog: RenderCatalog?): Pair<JSONObject,DisplayMessage> {
        val result = StructuredTurnSupport.decode(call,catalog)
        require(result is RenderOutcome.Ready) { result.userMessage() }
        return JSONObject(StructuredSnapshots.encode(call.arguments,catalog)) to result.message
    }
}
