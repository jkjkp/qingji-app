package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.Completion
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.ProposalRepository
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

private val ledgerTerms = Regex("账|帐|支出|收[入支]|开销|消费|流水|备注|每笔|这笔")
private val checkTerms = Regex("核[对实]|检查|查[查询看下]|有无|是否|空|缺|没[有填写]|未[填写]|都[有填]|漏|存在|补[全齐上]|补一下|补标题|完善|生成")
private val fillTerms = Regex("补|添加|加[上下一]|填[上写好]|生成|起个|完善")
private val negative = Regex("不要|不必|不用|别[加补改填]|先不|只查|只看")
private val verifyAgain = Regex("^(?:请|麻烦|帮我|那|你|再|还|重新|都|也|能否|能不能)*(?:确认|确定|检查|核[对实]|查|看|其他|其它|剩下|其余|还有|有遗漏|还有漏|继续|下一页).{0,12}$")
private val clearTitle = Regex("清空.{0,40}标题|标题.{0,6}清空")
internal fun titleInquiry(input: String) = !clearTitle.containsMatchIn(input) && input.contains("标题") && checkTerms.containsMatchIn(input) &&
    !Regex("待办|想法|会话|文章").containsMatchIn(input)
private fun wantsFill(input: String) = !negative.containsMatchIn(input) && fillTerms.containsMatchIn(input) &&
    !Regex("是否|有没有|都填|填好了吗|确定|为什么|填了没|已填写|填写过|没填写|未填写").containsMatchIn(
        input.replace(Regex("(?:补齐|补上|补全).*"),"补"))

private const val REVIEW = "titleReview"

internal class TitleReview(
    private val repo: TurnRepository, private val proposals: ProposalRepository?,
    private val tools: ToolRegistry, private val turn: SessionTurn, private val today: LocalDate,
) {
    private val range = LedgerScope(tools,today)
    private suspend fun finish(message: JSONObject) = repo.checkpoint(turn,"terminal",listOf(message))

    /** 范围只从当前用户、上次本地核实凭据或显式选择恢复。模型正文、摘要不提供范围或写权限。 */
    suspend fun handle(rows: List<SessionMessage>, input: String, choice: String?): SessionTurn? {
        if (turn.captureId != null || turn.resumeMessageId != null) return null
        if (turn.roundCount==0 && choice==null) {
            JSONObject(turn.params ?: "{}").optJSONObject("localReview")?.let { local ->
                return review(local.getJSONObject("query"),local.optBoolean("preview"))
            }
        }
        if (turn.roundCount > 0 || choice != null) {
            val operations = proposals?.ofTurn(turn.conversationId,turn.id).orEmpty()
            val scope = operations.firstOrNull()?.let { JSONObject(it.payload).optJSONObject(REVIEW) }
            if (scope != null) return review(scope,false,operations)
            if (choice == null || rows.none { it.turnId==turn.id && it.role=="assistant" &&
                    it.payload?.contains("\"reviewScope\":true")==true }) return null
        }
        val previous = rows.lastOrNull { it.turnId != turn.id && it.turnId != null && it.role=="assistant" }
        val prior = previous?.payload?.let { runCatching { JSONObject(it).optJSONObject(REVIEW) }.getOrNull() }
            ?.takeIf { it.optJSONObject("query")!=null }
        val text = choice ?: input
        val needsCheck = titleInquiry(input) &&
            (ledgerTerms.containsMatchIn(input) || prior!=null || range.allHistory.containsMatchIn(input))
        val follow = prior != null && !Regex("待办|想法|提醒|日期|金额|支出多少|明细").containsMatchIn(text) &&
            (verifyAgain.matches(text) || text.contains("没有") || text.contains("漏") ||
                (text.length<=20 && fillTerms.containsMatchIn(text)))
        if (!needsCheck && !follow) return null
        val fill = wantsFill(input) && !Regex("查一下|核实|再确认|你确定").containsMatchIn(input.substringBefore("补"))
        val correction = follow && !wantsFill(text) && (text.contains("没有") || text.contains("漏"))
        val keepScope = prior!=null && !Regex("全部历史|全历史|整个账本|所有月份|所有时间").containsMatchIn(text) &&
            (follow || Regex("确定|确认|重新|再查|复查|核对过|真的吗").containsMatchIn(text))
        val inherited = prior?.optJSONObject("query")
        val query = when {
            correction && inherited!=null -> JSONObject(inherited.toString())
            else -> range.explicitPeriod(text) ?: when {
                range.timeReference.containsMatchIn(text) && !text.contains("所有月份") -> return null
                range.allHistory.containsMatchIn(text) && !keepScope -> JSONObject().put("scope","all")
                inherited!=null -> JSONObject(inherited.toString())
                else -> return askRange()
            }
        }
        if (!correction && !range.applyFilters(input,query)) return unsupported()
        val continuation = follow && (text.contains("下一页") || text.contains("继续"))
        if (continuation && !prior.has("next") && prior.has("version"))
            return finish(assistant("上次结果已到最后一页。可重新检查最新记录。").put(REVIEW,
                JSONObject().put("query",query)))
        if (continuation && prior.has("next") && inherited?.toString()==query.toString())
            query.put("result_handle",prior.getString("next"))
        else if (fill && follow && prior.has("page") && inherited?.toString()==query.toString())
            query.put("result_handle",prior.getString("page"))
        return review(query,fill,correction=correction,prior=prior)
    }

    private suspend fun unsupported() = finish(assistant("暂时无法确认筛选条件。请指定一个类别或清楚的日期范围，尚未修改。"))

    private suspend fun askRange(): SessionTurn {
        val args = JSONObject().put("question","要检查哪个范围的账目标题？")
            .put("options",JSONArray(listOf("全部历史","本月")))
        val call = ToolCall(UUID.randomUUID().toString(),"ask_user",args.toString())
        val message = Completion.Success("",listOf(call),"tool_calls").message().put("reviewScope",true)
        return proposals?.ask(turn,call.input(),message)
            ?: finish(assistant("尚未核实标题。请指定全部历史或要检查的日期范围。"))
    }

    /** 工具路由也进入同一出口，直接读取，不让模型根据金额目录猜测核实进度。 */
    suspend fun requested(call: ToolCall, input: String): SessionTurn? {
        if (call.name!="query_ledger" || clearTitle.containsMatchIn(input)) return null
        val args = runCatching { JSONObject(call.arguments) }.getOrNull() ?: return null
        if (args.optString("want")!="title_audit" && !(input.contains("标题") && checkTerms.containsMatchIn(input))) return null
        args.remove("missing_title")
        if (range.allHistory.containsMatchIn(input) && !range.timeReference.containsMatchIn(input)) {
            args.remove("start"); args.remove("end"); args.put("scope","all")
        }
        if (range.timeReference.containsMatchIn(input) && args.has("scope")) return askRange()
        // 模型可解释复杂日期，不能自行缩小集合或从某页开始。
        if (args.has("result_handle") || (args.optString("type","all")!="all" &&
                !input.contains(if (args.optString("type")=="expense") "支出" else "收入")) ||
            (args.optBoolean("refund_only") && "退款" !in input)) return unsupported()
        if (listOf("keyword","category","exact_title","id").any {
                args.has(it) && !input.contains(args.optString(it))
            }) return finish(assistant("查询条件与请求不一致，尚未核实。请说明要检查的账目范围。"))
        if (!range.applyFilters(input,args)) return unsupported()
        return review(args,titleInquiry(input) && wantsFill(input))
    }

    internal suspend fun review(
        query: JSONObject, fill: Boolean, operations: List<SessionProposal> = emptyList(), correction: Boolean = false,
        prior: JSONObject? = null,
    ): SessionTurn {
        val saved = operations.count { it.status=="done" && JSONObject(it.payload).has("saved") }
        val prefix = when {
            saved>0 -> "已补齐 ${saved} 笔。" +
                if (operations.size>saved) "本批跳过 ${operations.size-saved} 笔。" else ""
            operations.isNotEmpty() -> "本批未保存。"
            correction -> "已根据你的反馈重新检查。"
            else -> ""
        }
        val args = JSONObject(query.toString()).put("want","title_audit")
        val result = try {
            tools.prepare(ToolCall("audit","query_ledger",args.toString())).run()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (result==null || result.optString("audit")!="title" || result.optString("version").isBlank() ||
            result.optLong("checked",-1)!=result.optLong("count",-2) || result.optLong("unknown",-1)!=0L ||
            result.optLong("missing",-1) !in 0L..result.optLong("count",-1)) {
            val reason = if (result?.optString("coverage")=="stale") "账目已变化，请重新检查。" else "暂时无法核实标题，请重试。"
            args.remove("result_handle")
            return finish(assistant(prefix+reason).put(REVIEW,JSONObject().put("query",args)))
        }
        val count = result.getLong("count")
        val missing = result.getLong("missing")
        val items = result.getJSONArray("items")
        val scope = result.getJSONObject("query")
        val label = buildList {
            add(if (scope.has("scope")) "全部历史" else "${scope.getString("start")} 至 ${scope.getString("end")}")
            listOf("category","keyword","exact_title").forEach { if (scope.has(it)) add(scope.getString(it)) }
            if (scope.has("id")) add("指定账目")
            if (scope.optString("type")=="expense") add("支出")
            if (scope.optString("type")=="income") add("收入")
            if (scope.optBoolean("refund_only")) add("退款")
        }.joinToString(" · ")
        val change = when {
            prior==null || !prior.has("version") || prior.optJSONObject("query")?.toString()!=scope.toString() -> ""
            args.has("result_handle") || correction -> ""
            prior.optString("version")==result.getString("version") -> "复查结果未变。"
            else -> "数据已更新，上次缺 ${prior.optLong("missing")} 笔。"
        }
        val text = prefix + change + label + when {
            count==0L -> "没有匹配的账目。"
            missing==0L -> "共 $count 笔，均已填写标题。"
            else -> "已检查 $count 笔，${if (saved>0) "还" else ""}有 $missing 笔缺标题。"
        }
        val evidence = JSONObject().put("query",scope).put("version",result.getString("version"))
            .put("count",count).put("missing",missing).put("next",result.opt("result_handle"))
            .put("page",args.opt("result_handle")).put("items",items).put("refs",result.getJSONArray("refs"))
        val page = if (missing>items.length()) "本页列出 ${items.length()} 笔。" else ""
        val answer = assistant(text+page).put(REVIEW,evidence)
        if (fill && items.length()>0 && proposals!=null) {
            try {
                buildTitleBatch(turn,proposals,tools,answer,scope,items)?.let { return it }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                val current = repo.turn(turn.conversationId,turn.id)
                if (current!=turn) return current
                return finish(assistant("准备预览时无法确认原记录，尚未修改。请重新检查。")
                    .put(REVIEW,JSONObject().put("query",scope)))
            }
            answer.put("content",text+page+"没有可靠的修改建议，请查看缺失记录。尚未修改。")
        }
        return finish(answer)
    }
}
