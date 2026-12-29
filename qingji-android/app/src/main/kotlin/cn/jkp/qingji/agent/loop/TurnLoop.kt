package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.domain.interaction.containsInternalReceipt

import cn.jkp.qingji.agent.Paused
import cn.jkp.qingji.data.conversation.isV3
import cn.jkp.qingji.agent.InterruptedByMessage
import cn.jkp.qingji.agent.structured.DisplayMessage
import cn.jkp.qingji.agent.structured.RenderCatalog
import cn.jkp.qingji.agent.structured.StructuredTurnSupport
import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.ToolCallInput
import cn.jkp.qingji.data.conversation.TurnRepository

import cn.jkp.qingji.domain.interaction.initialPeriod
import cn.jkp.qingji.domain.time.TimeProvider
import cn.jkp.qingji.domain.time.SystemTimeProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.*

fun interface Model {
    /** 与实际请求使用同一系统提示，给动态目录和类别留出空间后再填入旧消息。 */
    fun v3System(turn: SessionTurn, history: JSONArray): String =
        V3Prompt.system(turn,emptyList(),StructuredTurnSupport.catalog(history))
    suspend fun reply(turn: SessionTurn, history: JSONArray, tools: JSONArray): Completion
}

class TurnLoop(private val repo: TurnRepository, private val tools: ToolRegistry, private val model: Model,
               private val proposals: ProposalRepository? = null, private val clock: TimeProvider = SystemTimeProvider,
               private val fallback: Model? = null,
               private val delivery: suspend (Long,JSONObject) -> String = { _,_ -> "" },
               private val offline: Boolean = false,
               private val display: ((DisplayMessage, RenderCatalog?) -> Unit)? = null,
               private val trace: ((SessionTurn,String)->Unit)? = null,
               private val answerReview: Model? = null) {
    suspend fun run(cid: String, id: Long): SessionTurn = repo.runOnce(cid,id) {
        try {
            execute(cid,id)
        } catch (e: CancellationException) {
            if (e is Paused) throw e
            withContext(NonCancellable) {
                repo.interrupt(cid,id,e is InterruptedByMessage)
            }
            throw e
        }
    }

    private suspend fun execute(cid: String, id: Long): SessionTurn {
        var turn = repo.turn(cid, id)
        if (turn.detachedDraft || turn.status == "terminal" || proposals?.waiting(cid, id) == true) return turn
        if (turn.isV3) return V3Loop(repo,tools,model,proposals,clock,fallback,delivery,offline,display,trace,answerReview).run(turn)
        require(JSONObject(turn.params ?: "{}").optInt("draftProtocol")<3) { "无法在旧协议中执行该回合" }
        val resuming = turn.status=="waiting_user"
        if (resuming && turn.lastError == null) return turn
        if (resuming) turn = repo.checkpoint(turn,"running", signature = null)
        val start = clock.nowMillis()
        val cache = mutableMapOf<String,String>()
        val signatures = mutableMapOf<String,String>()
        val budget = ContextBudget(repo,turn,tools.definitions())
        val rows = budget.rows()
        // 同一轮的调用签名与结果缓存，用于识别重复调用；上下文本身由 ModelContextBuilder 统一构建。
        var choice: String? = null
        for (row in rows.filter { ModelContextBuilder.included(it,id) && it.turnId == id }) {
            val message = runCatching { JSONObject(requireNotNull(row.payload)) }.getOrNull() ?: continue
            message.optJSONArray("tool_calls")?.let { calls ->
                repeat(calls.length()) {
                    val call = calls.getJSONObject(it)
                    val fn = call.getJSONObject("function")
                    signatures[call.getString("id")] = ToolCall("",fn.getString("name"),fn.getString("arguments")).signature()
                }
            }
            signatures[row.toolCallId]?.let { key ->
                val result = message.getString("content")
                cache[key] = result
                if (key.startsWith("ask_user:")) {
                    val reply = JSONObject(result)
                    if (reply.optString("status") == "answered") choice = reply.optString("answer")
                }
            }
        }
        val source = rows.firstOrNull {
            it.turnId == id && it.role == "user" && it.kind == "message"
        }
        val input = source?.content.orEmpty()
        val progress = TurnProgress(cache.values)
        if (resuming) cache.keys.removeAll { it.startsWith("query_") || it.startsWith("search:") }
        val now = turn.sentAt()
        val params = JSONObject(turn.params ?: "{}")
        val scope = TurnScope.from(input, rows.filter {
            it.turnId != id && it.role == "user" && it.kind == "message"
        }.mapNotNull { it.content }, choice)
        val independent = turn.canCapture(input,params,scope,source?.replyToMessageId != null)
        if (turn.captureId != null && turn.roundCount == 0 && !independent) return repo.holdCapture(turn)
        if (params.has("draftTarget")) return DraftTurn(repo,requireNotNull(proposals),model,offline).run(turn,rows)
        val review = TitleReview(repo,proposals,tools,turn,now.toLocalDate())
        review.handle(rows,input,choice)?.let { return it }
        val evidence = ReadEvidence(tools,now.toLocalDate())
        if (!resuming) cache.forEach { (signature,raw) -> evidence.add(signature,raw) }
        val followUp = proposals?.let { RecordFollowUp(repo,it,tools,turn,now,delivery) }
        followUp?.handle(rows,input,choice)?.let { return it }
        val history = ModelContextBuilder.build(rows,id)
        var capture = params.optString("support") == "none" || params.has("capture")
        val canStartCapture = independent && turn.roundCount == 0 && choice == null && signatures.isEmpty()
        suspend fun unavailable(reason: String): SessionTurn = if (canStartCapture && turn.roundCount == 0)
            repo.defer(turn,reason)
        else repo.checkpoint(turn,"waiting_user",error = "$reason。已保留原话，请稍后继续。")
        var stale = turn.noProgressSignature?.substringBefore(':')?.toIntOrNull() ?: 0
        var displayRetried = false
        var repair: MissedWrite? = null
        val candidate = if (turn.roundCount==0 && proposals!=null && !capture && choice==null &&
            turn.resumeMessageId==null && signatures.isEmpty()) clearWrite(input)?.takeIf {
                scope.allows(it.name) && it.definitions(tools.definitions()).length()==1
            } else null
        if (turn.noProgressSignature==REPAIR_WRITE && proposals?.ofTurn(cid,id).isNullOrEmpty())
            return repo.checkpoint(turn,"terminal",listOf(candidate?.failure() ?: assistant("本次操作未保存。")))
        while (turn.roundCount < 32) {
            val operations = proposals?.ofTurn(cid,id).orEmpty()
            val simple = operations.singleOrNull()?.let {
                val payload = JSONObject(it.payload)
                it.hasReminder() || payload.has("period") || payload.optBoolean("localEdit") ||
                    (writeIntent.containsMatchIn(input) && payload.optJSONArray("batch")?.length()==2)
            } == true
            if (operations.isNotEmpty() && (offline || capture || operations.none { it.status=="done" } ||
                (simple && !compound.containsMatchIn(input)))) {
                return repo.checkpoint(turn,"terminal",listOf(receipt(operations,delivery)))
            }
            if (offline) return unavailable(if (canStartCapture) "网络不可用，联网后将自动归纳" else "网络不可用")
            if (capture && (!canStartCapture || fallback == null)) return unavailable("当前模型无法处理这次请求")
            val remaining = 180000L - (clock.nowMillis() - start)
            val request = budget.request(history) ?: return repo.checkpoint(turn,"terminal",error="本条内容超过模型上下文，请缩短后重试")
            if (request !== history) evidence.truncated = true
            val base = repo.lastSeq(turn.conversationId)
            val retry = repair
            val response = withTimeoutOrNull(remaining) {
                if (retry!=null) return@withTimeoutOrNull model.reply(turn,request,retry.definitions(tools.definitions()))
                val available = if (candidate?.errand==true && turn.roundCount==0 && !capture)
                    candidate.definitions(tools.definitions()) else scope.definitions(tools.definitions())
                val result = if (capture) requireNotNull(fallback).reply(turn,request,JSONArray())
                    else model.reply(turn,request,available)
                if (fallback != null && !capture && canStartCapture && turn.roundCount == 0 && result is Completion.Failure &&
                    result.code in listOf("rejected","server_error","bad_response")) {
                    capture = true
                    fallback.reply(turn,request,JSONArray())
                } else result
            }
            if (response == null && operations.isNotEmpty())
                return repo.checkpoint(turn,"terminal",listOf(receipt(operations,delivery)))
            val raw = if (retry!=null) {
                (response as? Completion.Success)?.takeIf { it.finishReason in listOf("stop","tool_calls") }
                    ?.let { retry.validated(it,tools) } ?: return repo.checkpoint(turn,"terminal",listOf(retry.failure()))
            } else if (candidate?.errand==true && !capture && turn.roundCount==0 && response is Completion.Success &&
                response.finishReason in listOf("stop","tool_calls") && !response.onlyDisplay(StructuredTurnSupport.enabled(turn))) {
                candidate.validated(response,tools) ?: return repo.checkpoint(turn,"terminal",listOf(candidate.failure()))
            } else response ?: return repo.checkpoint(turn,"waiting_user",error = progress.pause(true,operations),
                signature=progress.signature(stale,true,operations))
            if (raw is Completion.Failure && operations.isNotEmpty())
                return repo.checkpoint(turn,"terminal",listOf(receipt(operations,delivery)),error=raw.message)
            if (raw is Completion.Failure) return if (fallback != null || !independent)
                unavailable(raw.message) else repo.checkpoint(turn,"terminal",error = raw.message)
            raw as Completion.Success
            val reply = if (capture) raw.reviewableCapture(tools) ?: return unavailable("归纳结果无效") else raw
            if (reply.finishReason !in listOf("stop","tool_calls") || !reply.validProtocol(signatures) ||
                reply.text.containsInternalReceipt() || reply.calls.any { it.name in setOf("render_message","ask_user") && it.arguments.containsInternalReceipt() }) {
                if (operations.isNotEmpty()) return repo.checkpoint(turn,"terminal",listOf(receipt(operations,delivery)))
                if (reply.finishReason !in listOf("stop","tool_calls")) return repo.checkpoint(turn,"terminal",error = reply.finishReason)
                return repo.checkpoint(turn,"terminal",error="工具调用不完整或重复，本次没有保存。请重新尝试。")
            }
            if (candidate!=null && retry==null && turn.roundCount==0 && operations.isEmpty() && !capture &&
                reply.onlyDisplay(StructuredTurnSupport.enabled(turn))) {
                turn = repo.checkpoint(turn,"running",signature=REPAIR_WRITE)
                repair = candidate
                continue
            }
            reply.calls.forEach { signatures[it.id] = it.signature() }
            // 被拒绝的查询常伴随“先查本月支出”等计划文字，不将其作为真实操作展示。
            if (!scope.standaloneTask && reply.calls.any { !scope.allows(it.name) })
                return repo.checkpoint(turn,"terminal",listOf(assistant("本轮只查询记录，未执行修改。请重新指定要检查的范围。")))
            val requestMessage = reply.message()
            if (reply.calls.isNotEmpty()) requestMessage.put("content", "")
            val attempted = cache.keys.any { it.startsWith("propose_") || it.startsWith("complete_task:") }
            val repeatedWrite = operations.isNotEmpty() && reply.calls.any {
                it.name.startsWith("propose_") || it.name=="complete_task"
            }
            if (repeatedWrite && (!compound.containsMatchIn(input) || reply.calls.any { it.signature() in cache }))
                return repo.checkpoint(turn,"terminal",listOf(receipt(operations,delivery)))
            if (reply.calls.isEmpty()) {
                val checked = checkedAnswer(input,reply.text,operations,attempted,delivery,evidence) ?: requestMessage
                return repo.checkpoint(turn,"terminal",listOf(checked))
            }
            val batch = mutableListOf(requestMessage)
            // 展示调用只用于呈现，不能和业务工具同批执行；混用时整批拒绝，不产生写入。
            if (StructuredTurnSupport.enabled(turn) && reply.calls.any { it.name == StructuredTurnSupport.TOOL_NAME }) {
                val done = StructuredFinalizer(repo,proposals,delivery,display).finish(turn, reply, history, batch, scope, displayRetried, input, attempted,evidence)
                if (done != null) return done
                turn = repo.turn(cid, turn.id)
                displayRetried = true
                batch.forEach { history.put(it) }
                continue
            }
            // 提问是阻塞动作：单独一次 ask_user 直接挂起等用户回答，不执行其它工具、不写工具结果。
            val ask = reply.calls.singleOrNull()?.takeIf { it.name == "ask_user" }
            if (ask != null && proposals != null) {
                val parked = proposals.ask(turn, ToolCallInput(ask.id, ask.name, ask.arguments), requestMessage)
                if (parked != null) return parked
                val rejected = mutableListOf(requestMessage,JSONObject().put("role","tool").put("tool_call_id",ask.id)
                    .put("content",JSONObject().put("error","题目或选项无效，请直接按常识判断或换一种问法").toString()))
                turn = repo.checkpoint(turn,"running",rejected)
                rejected.forEach { history.put(it) }
                continue
            }
            // 即使厂商返回未声明的工具，也不能执行。保留回执以维持原调用顺序和提案下标。
            reply.calls.filterNot { scope.allows(it.name) }.forEach {
                cache[it.signature()] = JSONObject().put("error", scope.rejection(it.name)).toString()
            }
            if (operations.isEmpty() && scope.allows("query_ledger")) {
                reply.calls.firstOrNull { it.name=="query_ledger" }?.let { call ->
                    TitleReview(repo,proposals,tools,turn,now.toLocalDate()).requested(call,input)?.let { return it }
                }
            }
            val seenThisRound = mutableSetOf<String>()
            val prepared = reply.calls.associateBy { it.signature() }.filterKeys { it !in cache }.mapValues { tools.prepare(it.value) }
            val results = coroutineScope {
                prepared.mapValues { (_,action) -> async(Dispatchers.IO) {
                    try { action.run().toString() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { """{"error":"工具执行失败"}""" }
                } }.mapValues { it.value.await() }
            }
            cache.putAll(results)
            results.forEach { (signature, raw) -> evidence.add(signature,raw) }
            reply.calls.forEach {
                val result = if (it.writes() && !seenThisRound.add(it.writeKey()))
                    """{"error":"同批重复操作已忽略"}""" else cache.getValue(it.signature())
                batch.add(JSONObject().put("role","tool").put("tool_call_id",it.id).put("content",result))
            }
            if (reply.calls.any { it.name.startsWith("propose_") || it.name == "complete_task" }) {
                if (capture && !params.has("capture") && params.optString("support") != "none") {
                    params.put("support","none")
                    turn = repo.switchToCapture(turn,params)
                }
                val newTask = reply.calls.singleOrNull()?.name=="propose_task" && choice==null
                val period = if (newTask) initialPeriod(input,now) else null
                if (newTask && proposals != null) {
                    RecordFollowUp(repo,proposals,tools,turn,now,delivery).checkTime(input,batch[1],period)?.let { return it }
                }
                val placed = proposals?.place(turn,reply.calls.map { it.input() },batch,period,
                    origins=if (newTask) taskOrigins(input,batch[1],now) else emptyMap(), question=reply.confirmationQuestion())
                if (placed != null) {
                    if (placed.status != "running") return placed
                    turn = placed
                    // 确认卡可能刚在同一轮内被自动执行；按真实落库的工具结果续跑，不按位置猜。
                    val added = ModelContextBuilder.build(repo.after(cid,base).filter { it.role != "user" },id)
                    repeat(added.length()) { history.put(added.getJSONObject(it)) }
                    reply.calls.forEachIndexed { index,call -> cache[call.signature()] = batch[index+1].getString("content") }
                    continue
                }
                if (retry!=null) return repo.checkpoint(turn,"terminal",listOf(retry.failure()))
                reply.calls.forEachIndexed { i,call -> cache[call.signature()] = batch[i+1].getString("content") }
            }
            if (capture && turn.roundCount == 0) return repo.defer(turn,"归纳参数无效")
            stale = if (progress.advance(results.values)) 0 else stale + 1
            val timed = clock.nowMillis() - start >= 180000
            val pause = stale >= 2 || timed
            turn = repo.checkpoint(turn,if (pause) "waiting_user" else "running",batch,
                if (pause) progress.pause(timed,operations) else null,
                progress.signature(stale,timed,operations))
            if (pause) return turn
            batch.forEach { history.put(it) }
        }
        return repo.checkpoint(turn,"terminal",error = "达到循环保护上限")
    }
}
