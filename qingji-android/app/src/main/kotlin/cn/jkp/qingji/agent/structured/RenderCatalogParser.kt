package cn.jkp.qingji.agent.structured

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.MAX_VIEW_ROWS
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.CatalogRecord
import cn.jkp.qingji.domain.structured.CatalogCell
import cn.jkp.qingji.domain.structured.ViewKind

internal object RenderCatalogParser {
    private val VIEW_KEYS = setOf(
        "label", "allows", "columns", "styles", "unit", "value", "rows", "labels", "formats", "records",
    )
    private val UNIT = Regex("[a-z][a-z0-9_]{0,19}")
    private val RECORD_KIND = Regex("[A-Za-z][A-Za-z0-9_]{0,19}")

    fun parse(json: String): ParseResult<RenderCatalog> {
        val root = try {
            JSONObject(json)
        } catch (_: JSONException) {
            return ParseResult.Invalid(ErrorCode.BAD_JSON, "目录不是合法 JSON")
        }
        val keys = root.keys().asSequence().toSet()
        if (!keys.containsAll(setOf("scope", "views"))) {
            return ParseResult.Invalid(ErrorCode.FIELD_MISSING, "目录缺少 scope 或 views")
        }
        if (!setOf("scope", "values", "views", "suggestions").containsAll(keys)) {
            return ParseResult.Invalid(ErrorCode.FIELD_UNKNOWN, "目录含未声明字段")
        }
        val scope = (root.opt("scope") as? String)?.takeIf { STRUCTURED_ALIAS.matches(it) }
            ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "scope 必须是别名")

        val values = LinkedHashMap<String, String>()
        if (root.has("values") && root.optJSONObject("values") == null) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "values 必须是对象")
        }
        root.optJSONObject("values")?.let { object_ ->
            object_.keys().asSequence().sorted().forEach { alias ->
                if (!STRUCTURED_ALIAS.matches(alias)) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "values 别名不合法")
                }
                val text = object_.opt(alias) as? String
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "values 只接受字符串")
                if (text.length !in 1..2000 || text.isBlank()) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "values 文本不合法")
                }
                values[alias] = text
            }
        }

        val viewsObject = root.optJSONObject("views")
            ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "views 必须是对象")
        if (viewsObject.length() == 0) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "views 不能为空")
        }
        val views = LinkedHashMap<String, CatalogView>()
        viewsObject.keys().asSequence().sorted().forEach { alias ->
            if (!STRUCTURED_ALIAS.matches(alias)) {
                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "视图别名不合法")
            }
            when (val view = parseView(alias, viewsObject.optJSONObject(alias)
                ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "视图必须是对象"))) {
                is ParseResult.Invalid -> return view
                is ParseResult.Valid -> views[alias] = view.value
            }
        }

        val suggestions = ArrayList<String>()
        if (root.has("suggestions") && root.optJSONArray("suggestions") == null) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "suggestions 必须是数组")
        }
        root.optJSONArray("suggestions")?.let { array ->
            if (array.length() > 3) {
                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "suggestions 最多 3 条")
            }
            for (i in 0 until array.length()) {
                val prompt = array.opt(i) as? String
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "suggestions 只接受字符串")
                if (prompt.length !in 1..48 || prompt.isBlank() || prompt in suggestions) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "suggestions 文本不合法或重复")
                }
                suggestions += prompt
            }
        }

        return ParseResult.Valid(RenderCatalog(scope, views, values, suggestions))
    }

    private fun parseView(alias: String, view: JSONObject): ParseResult<CatalogView> {
        val keys = view.keys().asSequence().toSet()
        if (!keys.containsAll(setOf("label", "allows"))) {
            return ParseResult.Invalid(ErrorCode.FIELD_MISSING, "视图缺少 label 或 allows")
        }
        if (!VIEW_KEYS.containsAll(keys)) {
            return ParseResult.Invalid(ErrorCode.FIELD_UNKNOWN, "视图含未声明字段")
        }
        for (key in listOf("columns", "styles", "rows")) {
            if (view.has(key) && view.optJSONArray(key) == null) {
                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "$key 必须是数组")
            }
        }
        for (key in listOf("labels", "formats")) {
            if (view.has(key) && view.optJSONObject(key) == null) {
                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "$key 必须是对象")
            }
        }
        if (view.has("records") && view.optJSONArray("records") == null) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "records 必须是数组")
        }
        val label = (view.opt("label") as? String)
            ?.takeIf { it.length in 1..40 && it.isNotBlank() }
            ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "视图 label 不合法")

        val allows = LinkedHashSet<ViewKind>()
        val allowsArray = view.opt("allows") as? JSONArray
            ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "allows 必须是数组")
        if (allowsArray.length() !in 1..ViewKind.entries.size) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "allows 数量超出范围")
        }
        for (i in 0 until allowsArray.length()) {
            val kind = ViewKind.entries.firstOrNull { it.wire == allowsArray.opt(i) }
                ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "allows 含未知组件")
            if (!allows.add(kind)) {
                return ParseResult.Invalid(ErrorCode.DUPLICATE, "allows 重复")
            }
        }

        val columns = ArrayList<String>()
        view.optJSONArray("columns")?.let { array ->
            if (array.length() !in 1..6) {
                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "columns 数量超出范围")
            }
            for (i in 0 until array.length()) {
                val column = (array.opt(i) as? String)?.takeIf { STRUCTURED_ALIAS.matches(it) }
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "columns 只接受别名")
                if (column in columns) {
                    return ParseResult.Invalid(ErrorCode.DUPLICATE, "columns 重复")
                }
                columns += column
            }
        }

        val styles = LinkedHashSet<ChartStyle>()
        view.optJSONArray("styles")?.let { array ->
            if (array.length() !in 1..ChartStyle.entries.size) {
                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "styles 数量超出范围")
            }
            for (i in 0 until array.length()) {
                val style = ChartStyle.entries.firstOrNull { it.wire == array.opt(i) }
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "styles 含未知图型")
                if (!styles.add(style)) {
                    return ParseResult.Invalid(ErrorCode.DUPLICATE, "styles 重复")
                }
            }
        }

        val unit = view.opt("unit")?.let {
            (it as? String)?.takeIf { value -> UNIT.matches(value) }
                ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "unit 不合法")
        }
        val value = view.opt("value")?.let {
            integral(it) ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "value 必须是整数分")
        }

        val rows = ArrayList<List<CatalogCell>>()
        view.optJSONArray("rows")?.let { array ->
            if (array.length() > MAX_VIEW_ROWS) {
                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "rows 数量超出范围")
            }
            for (i in 0 until array.length()) {
                val row = array.opt(i) as? JSONArray
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "rows 每行必须是数组")
                if (columns.isNotEmpty() && row.length() != columns.size) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "rows 行宽必须与 columns 一致")
                }
                val cells = ArrayList<CatalogCell>(row.length())
                for (j in 0 until row.length()) {
                    when (val cell = row.opt(j)) {
                        is String -> {
                            if (cell.length !in 1..200 || cell.isBlank()) {
                                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "rows 文本不合法")
                            }
                            cells += CatalogCell.Text(cell)
                        }
                        is Int -> cells += CatalogCell.Amount(cell.toLong())
                        is Long -> cells += CatalogCell.Amount(cell)
                        else -> return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "rows 只接受文本或整数分")
                    }
                }
                rows += cells
            }
        }

        if (ViewKind.Metric in allows && (unit == null || value == null)) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "指标视图必须提供 unit 与 value")
        }
        if (ViewKind.Table in allows && columns.isEmpty()) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "表格视图必须提供 columns")
        }
        if (ViewKind.Chart in allows && styles.isEmpty()) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "图表视图必须提供 styles")
        }

        val labels = LinkedHashMap<String, String>()
        view.optJSONObject("labels")?.let { object_ ->
            object_.keys().asSequence().sorted().forEach { column ->
                if (column !in columns) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "labels 的键必须属于 columns")
                }
                val text = (object_.opt(column) as? String)
                    ?.takeIf { it.length in 1..20 && it.isNotBlank() }
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "labels 文本不合法")
                labels[column] = text
            }
        }
        val formats = LinkedHashMap<String, String>()
        view.optJSONObject("formats")?.let { object_ ->
            object_.keys().asSequence().sorted().forEach { column ->
                if (column !in columns) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "formats 的键必须属于 columns")
                }
                val format = (object_.opt(column) as? String)?.takeIf { UNIT.matches(it) }
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "formats 单位不合法")
                formats[column] = format
            }
        }
        val records = ArrayList<CatalogRecord>()
        view.optJSONArray("records")?.let { array ->
            if (array.length() > 50) {
                return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "records 数量超出范围")
            }
            for (i in 0 until array.length()) {
                val item = array.opt(i) as? JSONObject
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "records 每项必须是对象")
                if (!setOf("id", "kind", "title", "subtitle").containsAll(item.keys().asSequence().toSet())) {
                    return ParseResult.Invalid(ErrorCode.FIELD_UNKNOWN, "records 含未声明字段")
                }
                val id = item.opt("id")?.let { integral(it) }
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "记录 id 必须是整数")
                val kind = (item.opt("kind") as? String)?.takeIf { RECORD_KIND.matches(it) }
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "记录 kind 不合法")
                val title = (item.opt("title") as? String)
                    ?.takeIf { it.length in 1..80 && it.isNotBlank() }
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "记录标题不合法")
                val subtitle = item.opt("subtitle")?.let {
                    (it as? String)?.takeIf { text -> text.length in 1..80 && text.isNotBlank() }
                        ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "记录副标题不合法")
                }
                records += CatalogRecord(id, kind, title, subtitle)
            }
        }
        if (records.isNotEmpty() && ViewKind.RecordList !in allows && ViewKind.Reference !in allows) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "records 只用于记录列表或引用")
        }
        if (ViewKind.Reference in allows && records.size > 1) {
            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "引用视图最多一条记录")
        }
        return ParseResult.Valid(
            CatalogView(alias, label, allows, columns, styles, unit, value, rows, labels, formats, records),
        )
    }

    private fun integral(value: Any): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }
}
