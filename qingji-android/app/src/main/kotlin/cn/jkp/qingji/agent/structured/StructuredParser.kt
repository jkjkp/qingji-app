package cn.jkp.qingji.agent.structured

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import cn.jkp.qingji.domain.structured.ChartStyle

/** 解析失败类别，R3 再映射为用户文案；协议细节不进入界面。 */
enum class ErrorCode {
    BAD_JSON,
    BAD_VERSION,
    BAD_ROOT,
    UNKNOWN_BLOCK,
    LOCAL_NOT_ALLOWED,
    FIELD_MISSING,
    FIELD_UNKNOWN,
    FIELD_INVALID,
    TOO_MANY_BLOCKS,
    TOO_LONG,
    TOO_DEEP,
    DUPLICATE,
    UNBOUND_SOURCE,
    UNBOUND_COLUMN,
    UNBOUND_STYLE,
    UNBOUND_TEXT,
}

sealed interface ParseResult<out T> {
    data class Valid<T>(val value: T) : ParseResult<T>
    data class Invalid(val code: ErrorCode, val detail: String) : ParseResult<Nothing>
}

/**
 * v1 契约的唯一入口。模型侧只走 [parseModel] / [parseModelWire]，
 * 它拒绝一切本地块；[parseDisplay] 才允许本地块。二者共用同一套字段与长度校验。
 */
object StructuredProtocol {

    fun parseModel(json: String): ParseResult<List<ModelBlock>> =
        when (val root = parseRoot(json, allowLocal = false)) {
            is ParseResult.Invalid -> root
            is ParseResult.Valid -> ParseResult.Valid(
                root.value.blocks.map { (it as DisplayBlock.Model).block },
            )
        }

    /** 线上 C 模式：list.items 为字符串数组，先映射为单个文字片段再按内部 Schema 校验。 */
    fun parseModelWire(json: String): ParseResult<List<ModelBlock>> {
        val root = try {
            JSONObject(json)
        } catch (_: JSONException) {
            return ParseResult.Invalid(ErrorCode.BAD_JSON, "根对象不是合法 JSON")
        }
        root.optJSONArray("blocks")?.let { blocks ->
            for (i in 0 until blocks.length()) {
                val block = blocks.optJSONObject(i) ?: continue
                if (block.optString("type") != ModelKind.List.wire) continue
                val items = block.optJSONArray("items") ?: continue
                if ((0 until items.length()).any { items.opt(it) !is String }) continue
                val mapped = JSONArray()
                for (j in 0 until items.length()) {
                    mapped.put(JSONArray().put(JSONObject().put("text", items.optString(j))))
                }
                block.put("items", mapped)
            }
        }
        return parseModel(root.toString())
    }

    fun parseDisplay(json: String): ParseResult<DisplayMessage> = parseRoot(json, allowLocal = true)

    private fun parseRoot(json: String, allowLocal: Boolean): ParseResult<DisplayMessage> {
        val root = try {
            JSONObject(json)
        } catch (_: JSONException) {
            return ParseResult.Invalid(ErrorCode.BAD_JSON, "根对象不是合法 JSON")
        }
        val keys = root.keys().asSequence().toSet()
        if (!keys.containsAll(setOf("version", "blocks"))) {
            return ParseResult.Invalid(ErrorCode.FIELD_MISSING, "根对象缺少 version 或 blocks")
        }
        if (keys != setOf("version", "blocks")) {
            return ParseResult.Invalid(ErrorCode.FIELD_UNKNOWN, "根对象含未声明字段")
        }
        if (int(root, "version") != STRUCTURED_VERSION) {
            return ParseResult.Invalid(ErrorCode.BAD_VERSION, "不支持的协议版本")
        }
        val blocks = root.opt("blocks") as? JSONArray
            ?: return ParseResult.Invalid(ErrorCode.BAD_ROOT, "blocks 必须是数组")
        val max = if (allowLocal) MAX_DISPLAY_BLOCKS else MAX_MODEL_BLOCKS
        if (blocks.length() !in 1..max) {
            return ParseResult.Invalid(
                if (blocks.length() > max) ErrorCode.TOO_MANY_BLOCKS else ErrorCode.BAD_ROOT,
                "组件数量超出范围",
            )
        }
        val parsed = ArrayList<DisplayBlock>(blocks.length())
        for (i in 0 until blocks.length()) {
            val block = blocks.opt(i) as? JSONObject
                ?: return ParseResult.Invalid(ErrorCode.BAD_ROOT, "组件必须是对象")
            when (val result = parseBlock(block, allowLocal)) {
                is ParseResult.Invalid -> return result
                is ParseResult.Valid -> parsed += result.value
            }
        }
        return ParseResult.Valid(DisplayMessage(parsed))
    }

    private fun parseBlock(block: JSONObject, allowLocal: Boolean): ParseResult<DisplayBlock> {
        val type = block.opt("type") as? String
            ?: return ParseResult.Invalid(ErrorCode.FIELD_MISSING, "组件缺少 type")
        ModelKind.entries.firstOrNull { it.wire == type }?.let { kind ->
            return when (val result = parseModelBlock(block, kind)) {
                is ParseResult.Invalid -> result
                is ParseResult.Valid -> ParseResult.Valid(DisplayBlock.Model(result.value))
            }
        }
        LocalKind.entries.firstOrNull { it.wire == type }?.let { kind ->
            if (!allowLocal) {
                return ParseResult.Invalid(ErrorCode.LOCAL_NOT_ALLOWED, "模型输出不能包含本地组件")
            }
            return when (val result = parseLocalBlock(block, kind)) {
                is ParseResult.Invalid -> result
                is ParseResult.Valid -> ParseResult.Valid(DisplayBlock.Local(result.value))
            }
        }
        return ParseResult.Invalid(ErrorCode.UNKNOWN_BLOCK, "未知组件类型")
    }

    private fun parseModelBlock(block: JSONObject, kind: ModelKind): ParseResult<ModelBlock> {
        invalid(kind, block)?.let { return it }

        fun <T : ModelBlock> ok(value: T?): ParseResult<ModelBlock> =
            if (value == null) ParseResult.Invalid(ErrorCode.FIELD_INVALID, "${kind.wire} 字段不合法")
            else ParseResult.Valid(value)

        return when (kind) {
            ModelKind.Text -> {
                val style = TextStyle.entries.firstOrNull { it.wire == block.opt("style") }
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "text.style 不合法")
                val partsList = parts(block, "parts") ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "text.parts 不合法")
                if (style == TextStyle.Code && partsList.any { it !is MessagePart.Text || it.bold }) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "code 只允许无加粗文字")
                }
                ok(ModelBlock.Text(style, partsList))
            }

            ModelKind.Heading -> {
                val level = int(block, "level")
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "heading.level 必须是整数")
                if (level !in 1..3) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "heading.level 必须为 1–3")
                }
                val title = text(block, "title", 80)
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "heading.title 不合法")
                ok(ModelBlock.Heading(level, title))
            }

            ModelKind.List -> {
                val items = block.opt("items") as? JSONArray
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "list.items 必须是数组")
                if (items.length() !in 1..20) {
                    return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "list.items 数量超出范围")
                }
                val lines = ArrayList<List<MessagePart>>(items.length())
                for (i in 0 until items.length()) {
                    val wrapper = JSONObject().put("parts", items.opt(i))
                    lines += parts(wrapper, "parts")
                        ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "list 项不合法")
                }
                val ordered = block.opt("ordered") as? Boolean
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "list.ordered 必须是布尔值")
                ok(ModelBlock.BulletList(ordered, lines))
            }

            ModelKind.Quote -> ok(parts(block, "parts")?.let(ModelBlock::Quote))

            ModelKind.Divider -> ok(ModelBlock.Divider)

            ModelKind.Table -> {
                if (block.has("source")) {
                    val source = alias(block, "source")
                        ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "table.source 必须是别名")
                    val columns = aliases(block, "columns", 1..6)
                        ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "table.columns 不合法")
                    if (columns.distinct().size != columns.size) {
                        return ParseResult.Invalid(ErrorCode.DUPLICATE, "table.columns 重复")
                    }
                    ok(ModelBlock.ViewTable(source, columns))
                } else {
                    val headers = strings(block, "headers", 1..6, 32)
                        ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "table.headers 不合法")
                    val rows = block.opt("rows") as? JSONArray
                        ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "table.rows 必须是数组")
                    if (rows.length() !in 1..20) {
                        return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "table.rows 数量超出范围")
                    }
                    val cells = ArrayList<List<String>>(rows.length())
                    for (i in 0 until rows.length()) {
                        val row = rows.opt(i) as? JSONArray
                            ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "table 行必须是数组")
                        if (row.length() != headers.size) {
                            return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "静态表行宽必须与表头一致")
                        }
                        val values = ArrayList<String>(row.length())
                        for (j in 0 until row.length()) {
                            val cell = text(row, j, 200)
                                ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "静态表格子不合法")
                            values += cell
                        }
                        cells += values
                    }
                    ok(ModelBlock.StaticTable(headers, cells))
                }
            }

            ModelKind.Metric -> ok(alias(block, "source")?.let(ModelBlock::Metric))

            ModelKind.Chart -> ok(
                alias(block, "source")?.let { source ->
                    ChartStyle.entries.firstOrNull { it.wire == block.opt("style") }
                        ?.let { ModelBlock.Chart(source, it) }
                },
            )

            ModelKind.RecordList -> ok(alias(block, "source")?.let(ModelBlock::RecordList))

            ModelKind.Reference -> ok(alias(block, "source")?.let(ModelBlock::Reference))

            ModelKind.Actions -> {
                val prompts = strings(block, "prompts", 1..3, 48)
                    ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "actions.prompts 不合法")
                if (prompts.distinct().size != prompts.size) {
                    return ParseResult.Invalid(ErrorCode.DUPLICATE, "actions.prompts 重复")
                }
                ok(ModelBlock.Actions(prompts))
            }
        }
    }

    private fun parseLocalBlock(block: JSONObject, kind: LocalKind): ParseResult<LocalBlock> {
        invalid(kind.wire, block)?.let { return it }
        val ref = alias(block, "ref")
            ?: return ParseResult.Invalid(ErrorCode.FIELD_INVALID, "${kind.wire}.ref 必须是别名")
        val value = when (kind) {
            LocalKind.Proposal -> LocalBlock.Proposal(ref)
            LocalKind.Choice -> LocalBlock.Choice(ref)
            LocalKind.Form -> LocalBlock.Form(ref)
            LocalKind.Notice -> LocalBlock.Notice(ref)
            LocalKind.Result -> LocalBlock.Result(ref)
        }
        return ParseResult.Valid(value)
    }
}
