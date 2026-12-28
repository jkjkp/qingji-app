package cn.jkp.qingji.agent.structured

import org.json.JSONArray
import org.json.JSONObject

/** 字段白名单：未声明字段拒绝，缺失字段在对应解析中拒绝。 */
internal fun invalid(kind: ModelKind, block: JSONObject): ParseResult.Invalid? = when (kind) {
    ModelKind.Text -> keys(block, "text", setOf("type", "style", "parts"))
    ModelKind.Heading -> keys(block, "heading", setOf("type", "level", "title"))
    ModelKind.List -> keys(block, "list", setOf("type", "ordered", "items"))
    ModelKind.Quote -> keys(block, "quote", setOf("type", "parts"))
    ModelKind.Divider -> keys(block, "divider", setOf("type"))
    ModelKind.Table -> keys(block, "table", setOf("type", "source", "columns"), setOf("type", "headers", "rows"))
    ModelKind.Metric -> keys(block, "metric", setOf("type", "source"))
    ModelKind.Chart -> keys(block, "chart", setOf("type", "source", "style"))
    ModelKind.RecordList -> keys(block, "record_list", setOf("type", "source"))
    ModelKind.Reference -> keys(block, "reference", setOf("type", "source"))
    ModelKind.Actions -> keys(block, "actions", setOf("type", "prompts"))
}

internal fun invalid(kind: String, block: JSONObject): ParseResult.Invalid? =
    keys(block, kind, setOf("type", "ref"))

internal fun keys(block: JSONObject, name: String, vararg shapes: Set<String>): ParseResult.Invalid? {
    val present = block.keys().asSequence().toSet()
    if (shapes.none { present.containsAll(it) }) {
        return ParseResult.Invalid(ErrorCode.FIELD_MISSING, "$name 缺少必填字段")
    }
    if (shapes.none { it.containsAll(present) }) {
        return ParseResult.Invalid(ErrorCode.FIELD_UNKNOWN, "$name 含未声明字段")
    }
    return null
}

internal fun parts(block: JSONObject, key: String): List<MessagePart>? {
    val array = block.opt(key) as? JSONArray ?: return null
    if (array.length() !in 1..32) return null
    val result = ArrayList<MessagePart>(array.length())
    for (i in 0 until array.length()) {
        val part = array.opt(i) as? JSONObject ?: return null
        result += part(part) ?: return null
    }
    return result
}

internal fun part(part: JSONObject): MessagePart? {
    val keys = part.keys().asSequence().toSet()
    return when {
        keys == setOf("text") || keys == setOf("text", "bold") -> {
            val text = part.string("text") ?: return null
            val bold = if (keys.contains("bold")) part.opt("bold") as? Boolean ?: return null else false
            MessagePart.Text(text, bold)
        }
        keys == setOf("value") -> MessagePart.Value(part.alias() ?: return null)
        else -> null
    }
}

internal fun aliases(block: JSONObject, key: String, range: IntRange): List<String>? {
    val array = block.opt(key) as? JSONArray ?: return null
    if (array.length() !in range) return null
    val result = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        result += (array.opt(i) as? String)?.takeIf { STRUCTURED_ALIAS.matches(it) } ?: return null
    }
    return result
}

internal fun strings(block: JSONObject, key: String, range: IntRange, max: Int): List<String>? {
    val array = block.opt(key) as? JSONArray ?: return null
    if (array.length() !in range) return null
    val result = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        result += text(array, i, max) ?: return null
    }
    return result
}

internal fun alias(block: JSONObject, key: String): String? =
    (block.opt(key) as? String)?.takeIf { STRUCTURED_ALIAS.matches(it) }

internal fun JSONObject.alias(): String? =
    (opt("value") as? String)?.takeIf { STRUCTURED_ALIAS.matches(it) }

internal fun int(block: JSONObject, key: String): Int? = when (val value = block.opt(key)) {
    is Int -> value
    is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
    else -> null
}

internal fun JSONObject.string(key: String): String? = text(this, key, 2000)

internal fun text(container: JSONObject, key: String, max: Int): String? {
    val value = container.opt(key) as? String ?: return null
    return value.takeIf { it.length in 1..max && it.isNotBlank() && clean(it) }
}

internal fun text(array: JSONArray, index: Int, max: Int): String? {
    val value = array.opt(index) as? String ?: return null
    return value.takeIf { it.length in 1..max && it.isNotBlank() && clean(it) }
}

/** 拒绝控制字符和不成对的代理项，避免展示层出现不可见或损坏文本。 */
internal fun clean(value: String): Boolean {
    var i = 0
    while (i < value.length) {
        val c = value[i]
        when {
            c.code < 0x20 && c != '\n' && c != '\t' && c != '\r' -> return false
            c.isHighSurrogate() -> {
                if (i + 1 >= value.length || !value[i + 1].isLowSurrogate()) return false
                i++
            }
            c.isLowSurrogate() -> return false
        }
        i++
    }
    return true
}
