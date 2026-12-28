package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.ledger.LedgerQuery
import cn.jkp.qingji.data.ledger.LedgerRepository
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

internal fun ledgerRow(id: Long, title: String?, note: String?, category: String?): JSONObject {
    val name = title?.takeIf(String::isNotBlank) ?: note?.takeIf(String::isNotBlank) ?: category.orEmpty()
    return row("LEDGER", id, name)
        .put("title", title ?: JSONObject.NULL).put("note", note ?: JSONObject.NULL)
        .put("category", category).put("display_name", name)
        .put("display_source", when {
            !title.isNullOrBlank() -> "title"
            !note.isNullOrBlank() -> "note"
            else -> "category"
        }).put("missing_title", title.isNullOrBlank())
}

internal fun ledgerReadTool(ledger: LedgerRepository, zone: ZoneId): Tool =
object : ReadTool(
    "query_ledger",
    "查账。日期 start/end 含当天 YYYY-MM-DD，或 scope=all 查全部历史。want=title_audit 核实标题并只列缺失候选，total 统计收支，category_share 分类，trend 每日。" +
        "可按 id、exact_title 精确查，或 category、type(expense/income/all)、refund_only、keyword、missing_title(true/false) 筛选，sort=recent/amount_desc。金额分。翻页保持原条件并传 result_handle。",
    listOf("start","end","scope","category","want","type","refund_only","keyword","sort","missing_title","exact_title","id"),
) {
    override fun validate(args: JSONObject) {
        super.validate(args)
        if (args.has("scope")) require(args.getString("scope")=="all" && !args.has("start") && !args.has("end"))
        else dateWindow(args,zone)
        require(args.optString("want","total") in listOf("total","category_share","trend","title_audit"))
        require(args.optString("type","all").lowercase() in listOf("expense","income","all"))
        for (flag in listOf("refund_only","missing_title")) {
            require(!args.has(flag) || args.getString(flag).lowercase() in listOf("true","false"))
        }
        require(!args.has("id") || (args.getString("id").toLongOrNull() ?: 0L) > 0)
        require(!args.has("missing_title") || args.optString("want") != "title_audit")
        require(args.optString("sort","recent") in listOf("recent","amount_desc"))
    }

    override suspend fun execute(args: JSONObject): JSONObject {
        fun arg(key: String) = args.optString(key).takeIf(String::isNotBlank)
        val q = LedgerQuery(
            if (args.has("scope")) null else dateWindow(args,zone),
            arg("category"),arg("type")?.lowercase()?.takeUnless { it=="all" },
            arg("refund_only").toBoolean(),arg("keyword")?.trim(),arg("id")?.toLong(),arg("exact_title"),
            arg("missing_title")?.toBoolean(),arg("sort")=="amount_desc",arg("want") ?: "total",
        )
        val page = ledger.read(q,arg(HANDLE),LIMIT)
            ?: return JSONObject().put("error","账目或查询条件已变化，请重新查询").put("coverage","stale")
        val totals = page.totals
        val rows = page.items.map { (entry,category) -> with(entry) {
            ledgerRow(id,title,note,category).put("amount_fen",amountFen).put("type",entryType)
                .put("refund",isRefund).put("occurred",occurredTime).put("version",updateTime)
                .put("occurred_date",epochDate(occurredTime,zone).toString())
        } }
        val summary = rows.isEmpty() && page.next != null
        val result = JSONObject()
            .put("items",JSONArray(rows))
            .put("refs",JSONArray(rows.map { JSONObject().put("kind","LEDGER").put("id",it.getLong("id")) }))
            .put("query", JSONObject(args.toString()).apply { remove(HANDLE) })
            .put("version",page.version).put("count",totals.count).put(HANDLE,page.next)
            .put("coverage",when {
                summary -> "summary"
                page.next != null || args.has(HANDLE) -> "page"
                else -> "complete"
            })
        if (q.mode=="title_audit") return result.put("audit","title")
            .put("checked",totals.count).put("missing",totals.missing).put("unknown",0)
        if (q.mode != "total") {
            result.put("chart_spec", JSONObject().put("type","bar").put("unit","cent")
                .put("label", if (q.mode=="trend") "每日支出" else "分类净支出")
                .put("points",JSONArray(page.points.map { JSONObject().put("label",it.name).put("value",it.amount) })))
        }
        return result.put("expense_fen",totals.expense).put("income_fen",totals.income)
            .put("net_fen",totals.income-totals.expense)
    }
}
