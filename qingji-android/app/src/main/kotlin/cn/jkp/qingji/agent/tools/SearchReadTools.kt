package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchQuery
import org.json.JSONObject

internal fun searchReadTool(search: SearchRepository): Tool =
object : ReadTool(
    "search",
    "按关键词跨待办、账单、想法全文搜索。可用 kind（TODO/LEDGER/IDEA/ALL）限定类型。不知道记录属于哪类或按词反查时使用；按时间范围统计或复盘请用对应查询工具。",
    listOf("keyword", "kind"),
    listOf("keyword"),
) {
    override fun validate(args: JSONObject) {
        super.validate(args)
        require(!args.has("kind") || args.getString("kind").uppercase() in listOf("TODO", "LEDGER", "IDEA", "ALL"))
    }

    override suspend fun execute(args: JSONObject): JSONObject {
        val kinds = when (args.optString("kind", "ALL").uppercase()) {
            "TODO" -> setOf(SearchKind.TODO)
            "LEDGER" -> setOf(SearchKind.LEDGER)
            "IDEA" -> setOf(SearchKind.IDEA)
            else -> SearchKind.entries.toSet()
        }
        val query = SearchQuery(text = args.getString("keyword"), kinds = kinds)
        return page(args, search.search(query, LIMIT + 1, offset(args)).map {
            if (it.kind == SearchKind.LEDGER) {
                ledgerRow(it.id, it.ledgerTitle, it.ledgerNote, it.categoryName)
                    .put("amount_fen", it.amountFen).put("occurred", it.occurredAt)
            } else row(it.kind.name, it.id, it.title)
        }).put("counts", JSONObject().apply { search.counts(query).forEach { (kind, n) -> put(kind.name, n) } })
    }
}
