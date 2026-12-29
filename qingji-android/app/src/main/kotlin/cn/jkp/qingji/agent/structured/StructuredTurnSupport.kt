package cn.jkp.qingji.agent.structured

import cn.jkp.qingji.domain.interaction.recordName
import cn.jkp.qingji.agent.transport.ToolCall
import cn.jkp.qingji.data.conversation.session.SessionTurn
import cn.jkp.qingji.domain.ledger.money
import org.json.JSONArray
import org.json.JSONObject
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.CatalogCell
import cn.jkp.qingji.domain.structured.ViewKind

/**
 * R8 真实接入：从本回合已完成的工具结果生成只读目录，并把展示工具接到回合循环。
 * 只在回合参数带 structured=true 时启用，默认路径不变。
 */
object StructuredTurnSupport {
    const val TOOL_NAME = RenderContract.TOOL_NAME
    private const val SCOPE = "turn"

    fun enabled(turn: SessionTurn): Boolean = runCatching {
        JSONObject(turn.params ?: "{}").optBoolean("structured")
    }.getOrDefault(false)

    /** 没有可展示的数据时返回 null：按“无目录的普通解释”生成展示契约，只允许自由文字与静态块。 */
    fun catalog(history: JSONArray): RenderCatalog? {
        val views = LinkedHashMap<String, CatalogView>()
        val values = LinkedHashMap<String, String>()
        for (index in 0 until history.length()) {
            val message = history.optJSONObject(index) ?: continue
            if (message.optString("role") != "tool") continue
            val result = runCatching { JSONObject(message.optString("content")) }.getOrNull() ?: continue
            when {
                result.optString("status") == "done" -> {
                    // 写入已变更本地数据，写前只读查询生成的视图和标量已过期，清空以免写后仍展示旧状态。
                    views.clear()
                    values.clear()
                }
                result.optBoolean("overview") -> overview(result, views, values)
                result.has("expense_fen") -> ledger(result, views, values)
                else -> itemsView(result.optJSONArray("items"), views, values)
            }
        }
        if (views.isEmpty()) return null
        return RenderCatalog(SCOPE, views, values)
    }

    fun allowed(catalog: RenderCatalog?): Set<ModelKind> =
        RenderContract.available(catalog, ModelKind.entries.toSet())

    fun prompt(catalog: RenderCatalog?): String = RenderContract.prompt(catalog, allowed(catalog))

    fun tool(catalog: RenderCatalog?): JSONObject = RenderContract.tool(catalog, allowed(catalog))

    fun decode(call: ToolCall, catalog: RenderCatalog?): RenderOutcome =
        RenderDecoder.decodeArguments(call.arguments, catalog, allowed(catalog))

    private fun overview(
        result: JSONObject,
        views: MutableMap<String, CatalogView>,
        values: MutableMap<String, String>,
    ) {
        result.optJSONObject("ledger")?.let { ledger(it, views, values) }
        val completed = result.optJSONArray("completed_tasks")
        if (completed != null && completed.length() > 0) {
            val rows = (0 until minOf(completed.length(), 10)).mapNotNull { i ->
                val item = completed.optJSONObject(i) ?: return@mapNotNull null
                val title = item.recordName().trim().ifBlank { return@mapNotNull null }
                val date = item.optString("completed_date").ifBlank { item.optString("due") }.ifBlank { "—" }
                listOf(CatalogCell.Text(title), CatalogCell.Text(date))
            }
            if (rows.isNotEmpty()) {
                views["completed_tasks"] = CatalogView(
                    alias = "completed_tasks",
                    label = "已完成待办",
                    allows = setOf(ViewKind.Table),
                    columns = listOf("title", "date"),
                    rows = rows,
                    labels = mapOf("title" to "待办", "date" to "完成日期"),
                )
            }
        }
        val ideas = result.optJSONArray("ideas")
        if (ideas != null && ideas.length() > 0) {
            ideasTable("ideas", ideas, views)
        }
        val doneCount = result.optInt("completed_task_count")
        val ideaCount = result.optInt("idea_count")
        val ledgerSummary = values["summary"]
        values["overview_summary"] = buildString {
            append("完成 ").append(doneCount).append(" 项待办，记录 ").append(ideaCount).append(" 条想法")
            if (!ledgerSummary.isNullOrBlank()) append("；").append(ledgerSummary)
            else append("。")
        }
    }

    private fun itemsView(
        items: JSONArray?,
        views: MutableMap<String, CatalogView>,
        values: MutableMap<String, String>,
    ) {
        if (items == null || items.length() == 0) return
        val firstKind = items.optJSONObject(0)?.optString("kind").orEmpty()
        when (firstKind) {
            "TODO" -> {
                val rows = (0 until minOf(items.length(), 10)).mapNotNull { i ->
                    val item = items.optJSONObject(i) ?: return@mapNotNull null
                    if (item.optString("kind") != "TODO") return@mapNotNull null
                    val title = item.recordName().trim().ifBlank { return@mapNotNull null }
                    val section = item.optString("section").ifBlank { "—" }
                    val date = item.optString("completed_date")
                        .ifBlank { item.optString("due") }
                        .ifBlank { item.optString("start_date") }
                        .ifBlank { "—" }
                    listOf(CatalogCell.Text(title), CatalogCell.Text(section), CatalogCell.Text(date))
                }
                if (rows.isNotEmpty()) {
                    views["tasks"] = CatalogView(
                        alias = "tasks",
                        label = "待办列表",
                        allows = setOf(ViewKind.Table),
                        columns = listOf("title", "section", "date"),
                        rows = rows,
                        labels = mapOf("title" to "待办", "section" to "状态", "date" to "日期"),
                    )
                    values["task_summary"] = "本页 ${items.length()} 项待办。"
                }
            }
            "IDEA" -> {
                if (ideasTable("ideas", items, views)) {
                    values["idea_summary"] = "本页 ${items.length()} 条想法。"
                }
            }
        }
    }

    private fun ideasTable(
        alias: String,
        items: JSONArray,
        views: MutableMap<String, CatalogView>,
    ): Boolean {
        val rows = (0 until minOf(items.length(), 10)).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val text = item.optString("title").ifBlank { item.optString("content") }.ifBlank { item.recordName() }.trim()
            if (text.isBlank()) return@mapNotNull null
            val tags = item.optJSONArray("tags")?.let { array ->
                (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }.joinToString("、")
            }.orEmpty().ifBlank { "—" }
            val date = item.optString("occurred_date").ifBlank { "—" }
            listOf(CatalogCell.Text(text), CatalogCell.Text(tags), CatalogCell.Text(date))
        }
        if (rows.isEmpty()) return false
        views[alias] = CatalogView(
            alias = alias,
            label = "想法记录",
            allows = setOf(ViewKind.Table),
            columns = listOf("content", "tags", "date"),
            rows = rows,
            labels = mapOf("content" to "想法", "tags" to "标签", "date" to "日期"),
        )
        return true
    }

    private fun ledger(
        result: JSONObject,
        views: MutableMap<String, CatalogView>,
        values: MutableMap<String, String>,
    ) {
        val expense = result.optLong("expense_fen")
        val income = result.optLong("income_fen")
        val net = result.optLong("net_fen")
        val count = result.optInt("count")
        views["spend"] = metric("spend", "支出", expense)
        views["income"] = metric("income", "收入", income)
        views["net"] = metric("net", "结余", net)

        val chart = result.optJSONObject("chart_spec")
        if (chart != null) {
            val points = chart.optJSONArray("points")
            val rows = (0 until (points?.length() ?: 0)).mapNotNull { index ->
                val point = points?.optJSONObject(index) ?: return@mapNotNull null
                listOf(CatalogCell.Text(point.optString("label")), CatalogCell.Amount(point.optLong("value")))
            }
            if (rows.isNotEmpty()) {
                val style = when (chart.optString("type")) {
                    "line" -> ChartStyle.Line
                    "pie" -> ChartStyle.Pie
                    else -> ChartStyle.Bar
                }
                views["categories"] = CatalogView(
                    alias = "categories",
                    label = chart.optString("label").ifBlank { "分类支出" },
                    allows = setOf(ViewKind.Table, ViewKind.Chart),
                    columns = listOf("name", "amount"),
                    styles = setOf(style),
                    rows = rows,
                    labels = mapOf("name" to "分类", "amount" to "金额"),
                    formats = mapOf("amount" to "fen"),
                )
            }
        }
        // 从明细中提取按金额降序的支出排行，供追问“最大开销 / 前三”时直接展示具体项目与金额，避免反复复读总账。
        val expenses = topExpenses(result.optJSONArray("items"))
        if (expenses.isNotEmpty()) {
            views["top_expenses"] = CatalogView(
                alias = "top_expenses",
                label = "支出排行",
                allows = setOf(ViewKind.Table),
                columns = listOf("item", "category", "amount"),
                rows = expenses.map { (name, category, fen) ->
                    listOf(CatalogCell.Text(name), CatalogCell.Text(category), CatalogCell.Amount(fen))
                },
                labels = mapOf("item" to "项目", "category" to "类别", "amount" to "金额"),
                formats = mapOf("amount" to "fen"),
            )
            val first = expenses.first()
            val catPart = if (first.second.isNotBlank() && first.second != first.first) "（${first.second}）" else ""
            values["top_expense"] = "最大一笔支出是「${first.first}」$catPart，金额 ¥${money(first.third)}。"
            if (expenses.size >= 2) {
                val top3 = expenses.take(3).mapIndexed { i, (name, _, fen) ->
                    "${i + 1}. $name ¥${money(fen)}"
                }.joinToString("；")
                values["top3_expenses"] = "支出前${minOf(3, expenses.size)}：$top3。"
            }
        }
        values["summary"] = "支出 ¥" + money(expense) + "，收入 ¥" + money(income) + "，共 " + count + " 笔。"
    }

    private fun topExpenses(items: JSONArray?): List<Triple<String, String, Long>> {
        if (items == null) return emptyList()
        val list = ArrayList<Triple<String, String, Long>>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (!item.optString("type").equals("expense", ignoreCase = true)) continue
            val fen = item.optLong("amount_fen")
            if (fen <= 0L) continue
            val category = item.optString("category").trim()
            val name = item.recordName().trim().ifBlank { category.ifBlank { "支出" } }
            list += Triple(name, category.ifBlank { "未分类" }, fen)
        }
        return list.sortedByDescending { it.third }.take(5)
    }

    private fun metric(alias: String, label: String, fen: Long) = CatalogView(
        alias = alias, label = label, allows = setOf(ViewKind.Metric), unit = "fen", value = fen,
    )
}
