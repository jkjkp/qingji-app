package cn.jkp.qingji.agent.loop

import cn.jkp.qingji.agent.tools.ToolRegistry
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.SessionProposal
import cn.jkp.qingji.data.conversation.session.SessionTurn
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

private const val REVIEW = "titleReview"

/** 只接收显式的本地核实动作或已提交批次的复查。模型预览由受限的标题工具处理。 */
internal class TitleReview(
    private val repo: TurnRepository, private val tools: ToolRegistry, private val turn: SessionTurn,
) {
    private suspend fun finish(message: JSONObject) = repo.checkpoint(turn,"terminal",listOf(message))

    internal suspend fun review(query: JSONObject, operations: List<SessionProposal> = emptyList()): SessionTurn {
        val saved = operations.count { it.status=="done" && JSONObject(it.payload).has("saved") }
        val prefix = when {
            saved>0 -> "已补齐 ${saved} 笔。" +
                if (operations.size>saved) "本批跳过 ${operations.size-saved} 笔。" else ""
            operations.isNotEmpty() -> "本批未保存。"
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
        val text = prefix + label + when {
            count==0L -> "没有匹配的账目。"
            missing==0L -> "共 $count 笔，均已填写标题。"
            else -> "已检查 $count 笔，${if (saved>0) "还" else ""}有 $missing 笔缺标题。"
        }
        val evidence = JSONObject().put("query",scope).put("version",result.getString("version"))
            .put("count",count).put("missing",missing).put("next",result.opt("result_handle"))
            .put("page",args.opt("result_handle")).put("items",items).put("refs",result.getJSONArray("refs"))
        val page = if (missing>items.length()) "本页列出 ${items.length()} 笔。" else ""
        val answer = assistant(text+page).put(REVIEW,evidence)
        return finish(answer)
    }
}
