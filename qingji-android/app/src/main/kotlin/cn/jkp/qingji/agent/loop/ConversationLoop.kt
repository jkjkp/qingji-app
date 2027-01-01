package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.time.TimeProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** 每条新输入都有自己的运行。只有同一运行内尚未结束的函数调用属于模型协议。 */
internal class ConversationLoop(
    private val repo: TurnRepository, private val tools: ToolRegistry, private val model: Model,
    private val proposals: ProposalRepository?, private val clock: TimeProvider, private val fallback: Model?,
    private val delivery: DeliveryCheck, private val offline: Boolean,
    private val display: ((DisplayMessage,RenderCatalog?)->Unit)?,
    private val trace: ((SessionTurn,String)->Unit)?, private val answerReview: Model?,
) {
    private val started = clock.nowMillis()
    private fun remaining() = 180000L - (clock.nowMillis() - started)
    private val progress = TurnProgress(emptyList())
    private val observed = hashSetOf<String>()
    private var stalled = 0

    private suspend fun unavailable(turn: SessionTurn, reason: String): SessionTurn {
        if (turn.roundCount==0 && turn.resumeMessageId==null && JSONObject(turn.params!!).has("inputSeq"))
            return repo.defer(turn,reason)
        return repo.checkpoint(turn,"waiting_user",error=reason+"。已保留原话，可以稍后继续。")
    }

    private suspend fun finishExecution(turn: SessionTurn): SessionTurn? {
        val ops = proposals?.ofTurn(turn.conversationId,turn.id).orEmpty()
        if (ops.isEmpty()) return null
        if (ops.any { it.status=="placed" } || turn.status=="terminal") return turn
        trace?.invoke(turn,"执行回执 · 成功 ${ops.count { it.status=="done" }} / ${ops.size}")
        val audit = JSONObject(ops.first().payload).optJSONObject("titleReview")
        if (audit!=null) return TitleReview(repo,tools,turn).review(audit,ops)
        return repo.checkpoint(turn,"terminal",listOf(receipt(ops,delivery)))
    }

    suspend fun run(initial: SessionTurn): SessionTurn {
        try {
            return execute(initial).also { if (trace!=null) repo.describeRun(it,trace) }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: IllegalStateException) {
            val latest = repo.turn(initial.conversationId,initial.id)
            if (latest.status=="terminal" && latest.abortRequested) return latest
            throw failure
        }
    }

    private suspend fun execute(initial: SessionTurn): SessionTurn {
        var turn = initial
        finishExecution(turn)?.let { return it }
        if (turn.status=="waiting_user" && turn.lastError!=null)
            turn = repo.checkpoint(turn,"running",signature=null)
        if (turn.status!="running") return turn
        if (offline) return unavailable(turn,"网络不可用，已保留原话和会话关联")
        val memory = TurnContext(repo,turn)
        val enabled = StructuredTurnSupport.enabled(turn)
        val params = JSONObject(turn.params!!)
        val preview = params.optJSONObject("titlePreview")
        val definitions = conversationTools(tools,memory,proposals!=null).let { if (preview==null) it else it.titleTools() }
        val small = params.optLong("max",65536)<=16384L
        val base = if (small) definitions.compactDefinitions() else definitions
        val dispatch = ToolDispatch(repo,tools,memory,proposals?.let { ProposalActions(tools,it,model,trace) },display,trace)
        val signatures = mutableMapOf<String,String>()
        var capture = params.optString("support")=="none"
        var correction = JSONArray()
        var answerRetried = false
        var protocolRetried = false
        var formatHint = false
        var repair: String? = null
        var askOnly = false
        var skipOptionalQuestion = false
        var keepOriginal = false
        var taskRetry: TaskRetry? = null
        var continued = false
        if (turn.noProgressSignature==REPAIR_WRITE) return repo.notSaved(turn)
        val canCapture = turn.roundCount==0 && turn.resumeMessageId==null && fallback!=null &&
            !params.has("historyInputId") && !params.has("draftTarget") && preview==null &&
            (answerReview!=null || !params.has("pendingAtInput") && !params.optBoolean("openQuestionAtInput"))
        if (preview!=null && !capture) {
            turn = repo.titlePage(turn,preview,tools,dispatch.versions)
            if (turn.status!="running") return turn
        }
        if (capture && !canCapture) return unavailable(turn,"当前模型无法处理这次请求")
        repeat(32) {
            if (remaining()<=0) return pause(turn,true)
            val available = when {
                capture -> JSONArray()
                askOnly -> base.only("ask_user")
                keepOriginal -> JSONArray((0 until base.length()).map(base::getJSONObject).filterNot {
                    it.getJSONObject("function").getString("name") in setOf("cancel_proposal","update_proposal","confirm_proposal")
                })
                skipOptionalQuestion -> JSONArray((0 until base.length()).map(base::getJSONObject).filterNot {
                    it.getJSONObject("function").getString("name") == "ask_user"
                })
                taskRetry!=null -> base.only(requireNotNull(taskRetry).tool)
                repair!=null -> base.only(requireNotNull(repair))
                else -> JSONArray(base.toString())
            }
            if (enabled && !small && !capture && !askOnly && repair==null && taskRetry==null)
                available.put(renderTool(memory.catalog(correction)))
            val request = memory.request(available,correction) { model.systemPrompt(turn,it) } ?: return overflow(turn)
            val catalog = if (enabled) StructuredTurnSupport.catalog(request) else null
            if (capture && !request.independentCaptureCandidate())
                return unavailable(turn,"需要具备工具能力的模型继续处理")
            trace?.invoke(turn,contextSummary(request,available.length(),memory.visibleUserIds.size))
            val response = withTimeoutOrNull(remaining()) {
                if (capture) return@withTimeoutOrNull requireNotNull(fallback).reply(turn,request,JSONArray())
                val result = model.reply(turn,request,available)
                if (result is Completion.Failure && result.code in setOf("rejected","server_error","bad_response")
                    && canCapture && !protocolRetried && !answerRetried && request.independentCaptureCandidate() && turn.roundCount==0 && correction.length()==0) {
                    capture = true
                    requireNotNull(fallback).reply(turn,request,JSONArray())
                } else result
            } ?: return pause(turn,true)
            val latest = repo.turn(turn.conversationId,turn.id)
            if (latest!=turn) return latest
            if (response is Completion.Failure)
                return if (repair!=null) repo.notSaved(turn) else unavailable(turn,response.message)
            val raw = response as Completion.Success
            var reply = if (capture) raw.reviewableCapture(tools) ?: return unavailable(turn,"未能核实为独立录入") else raw
            val presentation = reply.presentation(catalog)
            if (reply.finishReason !in setOf("stop","tool_calls") || !reply.validProtocol(signatures,allowQuestionWithAdds=true) ||
                reply.calls.isNotEmpty() && reply.finishReason!="tool_calls" ||
                reply.calls.size>50 || reply.calls.isEmpty() && reply.text.isBlank() || reply.exposesProtocol(presentation)) {
                if (protocolRetried || correction.length()>0 || capture || repair!=null) return failure(turn)
                protocolRetried = true
                formatHint = true
                correction = JSONArray().put(assistant("上次响应格式无效，未执行。用自然语言回答，不照抄消息包装或工具返回的 JSON。代码示例用代码块。操作和展示只能通过原生工具调用，参数完整、标识独立。"))
                return@repeat
            }
            // 收到合法调用后即消费格式提示。后续澄清或字段纠正各自限次，不能再次取得自动写入资格。
            if (formatHint) {
                formatHint = false
                correction = JSONArray()
            }
            if (askOnly && reply.calls.singleOrNull()?.name!="ask_user") return failure(turn)
            val names = (if (capture) base else available).functionNames()
            if (repair!=null && reply.calls.singleOrNull()?.name!=repair) return repo.notSaved(turn)
            val render = reply.calls.singleOrNull()?.takeIf { it.name==StructuredTurnSupport.TOOL_NAME && it.name in names }
            val goal = reply.missedAddition()?.takeIf { render!=null }
            if ("ask_user" in names && !capture) reply = reply.checkAmounts(request)
            reply = reply.bindTargetOptions(repo,turn,request)
            val invalidClear = reply.clearRejection(memory.typedIds)
            val visible = if (invalidClear==null && answerReview!=null && goal==null) reply.reviewText(request,presentation,catalog) else null
            if (taskRetry?.accepts(TaskRetry.of(reply,visible?.tasks,request))==false) return failure(turn)
            val target = if (invalidClear==null && answerReview!=null && reply.checkTarget(request)) {
                val decision = withTimeoutOrNull(remaining()) {
                    answerReview.assess(turn,request,targetReview)
                } ?: return pause(turn,true)
                reply.matchTargets(repo,turn,request,decision)
            } else null
            if (target!=null) {
                repo.turn(turn.conversationId,turn.id).let { if (it!=turn) return it }
                if (target!=AnswerAssessment.Supported && target!=AnswerAssessment.Clarify)
                    return repo.checkpoint(turn,"waiting_user",error="无法核实要操作的项目，保留原内容。请明确是哪一项。")
            }
            val assessment = when {
                target==AnswerAssessment.Clarify -> target
                goal!=null -> AnswerAssessment.Missing(goal)
                answerReview!=null && visible!=null ->
                    withTimeoutOrNull(remaining()) { answerReview.assess(turn,request,visible) } ?: return pause(turn,true)
                else -> AnswerAssessment.Supported
            }
            if (visible!=null || target!=null) repo.turn(turn.conversationId,turn.id).let { if (it!=turn) return it }
            if (assessment is AnswerAssessment.Revise) {
                val retry = TaskRetry.of(reply,visible?.tasks,request)?.limitedBy(assessment.issue)
                if (retry==null || taskRetry!=null || repair!=null || capture)
                    return repo.checkpoint(turn,"waiting_user",error="这次的时间条件还没核实，已保留原话，尚未保存。")
                trace?.invoke(turn,"待办条件核对 · 退回一次 · "+assessment.issue.code)
                taskRetry = retry
                correction = JSONArray().put(assistant(retry.instruction(assessment.issue)))
                return@repeat
            }
            if (assessment==AnswerAssessment.Reconsider) {
                if (answerRetried || correction.length()>0 || repair!=null || capture)
                    return repo.checkpoint(turn,"waiting_user",error=if (reply.calls.isEmpty())
                        "暂时无法核实回答，原内容已保留。可以补充问题或重试。"
                        else "未能核对操作条件，本次没有提交。请核对后重试。")
                // 复核已判定是多问时，只在这次内部重答中撤去提问工具，不替模型选择记录类型。
                skipOptionalQuestion = reply.calls.singleOrNull()?.name == "ask_user"
                keepOriginal = visible?.feedbackOnly==true
                correction = JSONArray().put(assistant(if (keepOriginal) "原话没有明确要求更改原操作。保留旧卡，独立处理当前要求。查看和重发用 show_proposal。" else AgentPrompt.PREVIEW+"请核对全部原话与前面的提问。用户已提供的条件不必再问。类型前缀后的动作描述就是要记下的内容，不追问实施参数。${TASK_UNIT}多项同批提案，等待确认。"))
                return@repeat
            }
            if (assessment==AnswerAssessment.Clarify) {
                if (answerRetried || correction.length()>0 || repair!=null || capture || "ask_user" !in names)
                    return repo.checkpoint(turn,"waiting_user",error="还需要核实你的要求。本轮未保存记录。")
                trace?.invoke(turn,"需要澄清 · 只允许重新提问一次")
                askOnly = true
                val hint = if (target==AnswerAssessment.Clarify)
                    "当前指代无法区分多个待确认项目。只调用 ask_user。同卡两三项可一起修改时传 chooseFromInteractionId，不传 options。其他情况逐项提供带 targets 的选项。"
                else "缺少决定操作所必需的信息。请结合本轮原话，只用 ask_user 询问这个问题，不要提前生成操作。"
                correction = JSONArray().put(assistant(hint))
                return@repeat
            }
            // 复核没有有效结论时不能把候选当成仅仅文案有误。问题、卡和回答关联均保持原状。
            if (capture && assessment!=AnswerAssessment.Supported &&
                (params.has("pendingAtInput") || params.optBoolean("openQuestionAtInput")))
                return unavailable(turn,"无法确认是独立新增，已保留原话")
            if (assessment==AnswerAssessment.Unavailable && visible?.card==true) {
                trace?.invoke(turn,"未取得有效复核结果 · 保留原操作")
                return repo.checkpoint(turn,"waiting_user",error="暂时无法核实操作。本轮未保存记录，可继续核对。")
            }
            if (assessment==AnswerAssessment.Unsupported && visible?.optional==true) {
                trace?.invoke(turn,"可选文案未通过核对 · 仅保留可审阅的操作")
                reply = reply.withoutCopy()
            } else if (assessment!=AnswerAssessment.Supported) {
                if (visible?.card!=true && assessment is AnswerAssessment.Missing && assessment.tool in names && repo.canRepair(turn)) {
                    turn = repo.beginRepair(turn,render)
                    repair = assessment.tool
                    trace?.invoke(turn,"缺少提案 · 补调一次并强制确认")
                    return@repeat
                }
                trace?.invoke(turn,"回答核对未通过 · 未展示")
                if (assessment==AnswerAssessment.Unavailable || answerRetried || correction.length()>0)
                    return repo.checkpoint(turn,"waiting_user",error="暂时无法核实回答。本轮未保存记录，可继续核对。")
                correction = JSONArray().put(assistant("上一版回答缺少可核实的业务依据，请根据原话和实际结果重答，或补充查询。若要求图表，按原范围实际出图或说明限制。"))
                return@repeat
            }
            reply.calls.forEach { signatures[it.id] = it.signature() }
            if (reply.calls.isEmpty()) {
                val answer = assistant(reply.text.trim())
                dispatch.versions.audit?.let { answer.put("titleReview",it.auditDetails()) }
                return repo.checkpoint(turn,"terminal",listOf(answer))
            }
            val batch = mutableListOf(reply.message().put("content",""))
            val placed = if (invalidClear!=null) {
                batch += reply.calls.single().result(invalidClear)
                null
            } else dispatch.perform(turn,reply,batch,names,catalog,!capture && !continued && repair==null &&
                !protocolRetried && !answerRetried && correction.length()==0 && initial.lastError==null && assessment==AnswerAssessment.Supported,remaining(),request,answerReview,presentation)
            if (placed!=null) {
                if (placed.status=="running" && reply.calls.singleOrNull()?.name=="cancel_proposal") {
                    turn = placed
                    continued = true
                    correction = JSONArray()
                    return@repeat
                }
                if (placed.status=="running") return finishExecution(placed) ?: placed
                return placed
            }
            if (askOnly || taskRetry!=null) return failure(turn)
            if (capture) return unavailable(turn,"归纳参数无效，尚未保存")
            if (repair!=null) return repo.notSaved(turn)
            val bodies = batch.drop(1).map { row ->
                val body = JSONObject(row.getString("content"))
                if (body.has("error") && !body.has("code")) {
                    body.put("code","invalid_arguments")
                    row.put("content",body.toString())
                }
                row.getString("content")
            }
            val fresh = bodies.any { body -> !JSONObject(body).has("error") && observed.add(body) }
            // 已成功读取时，回答提示已消费。仍禁止本轮自动写入，时间复核有独立的一次修订。
            if (correction.length()>0 && bodies.all { !JSONObject(it).has("error") }) {
                correction = JSONArray()
                skipOptionalQuestion = false
                answerRetried = true
            }
            val advanced = progress.advance(bodies)
            stalled = if (fresh || advanced) 0 else stalled+1
            val timed = remaining()<=0
            trace?.invoke(turn,resultSummary(bodies))
            if (timed || stalled>=2) return pause(turn,timed,batch)
            turn = repo.checkpoint(turn,"running",batch,signature=progress.signature(stalled,false,emptyList()))
        }
        return pause(turn,false)
    }
    private suspend fun pause(turn: SessionTurn,timed: Boolean,batch: List<JSONObject> = emptyList()) =
        repo.checkpoint(turn,"waiting_user",batch,error=progress.pause(timed,emptyList()),
            signature=progress.signature(stalled,timed,emptyList()))

    private suspend fun failure(turn: SessionTurn) =
        repo.checkpoint(turn,"terminal",error="没有收到有效回复，请重试。")

    private suspend fun overflow(turn: SessionTurn) =
        repo.checkpoint(turn,"waiting_user",error="原话和工具信息超过模型容量，请缩小范围或切换模型后继续。")

    private fun JSONArray.independentCaptureCandidate(): Boolean {
        val metadata = JSONObject(getJSONObject(0).getString("content"))
        val inputs = metadata.getJSONArray("currentInputs")
        return inputs.length()==1 && !inputs.getJSONObject(0).has("interactionId") && !metadata.has("activeReference")
    }

    private fun JSONArray.only(name: String) = JSONArray((0 until length()).map(::getJSONObject).filter {
        it.getJSONObject("function").getString("name")==name
    })
}
