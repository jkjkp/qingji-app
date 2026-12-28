package cn.jkp.qingji.domain.interaction

import org.json.JSONObject
import org.json.JSONTokener

/**
 * Agent 正文里约定的本地组件 JSON。模型只用这些结构提出「问」与「建议」，
 * 动作与授权仍由本地决定；解析失败一律退化为普通文字，不丢原文。
 */
sealed interface LocalWidget {
    data class Option(val id: String, val label: String)
    data class Field(val key: String, val label: String, val kind: String, val options: List<Option> = emptyList())

    data class Choice(val question: String, val options: List<Option>, val allowCustomInput: Boolean) : LocalWidget
    data class Input(val question: String, val fields: List<Field>) : LocalWidget
    data class QuickReply(val items: List<Option>) : LocalWidget

    companion object {
        private val fieldKinds = setOf("text", "amount", "date", "time", "datetime", "select", "multiline")

        /** 解析结果：模型有时会把说明文字和 JSON 一起返回，说明文字要作为正文保留。 */
        data class Parsed(val prose: String?, val widget: LocalWidget)

        /** 正文里夹带组件 JSON 时，拆出前面的说明文字。 */
        fun parseAny(text: String?): Parsed? {
            if (text.isNullOrBlank()) return null
            val range = block(text) ?: return null
            val widget = parse(text.substring(range.first, range.last + 1)) ?: return null
            return Parsed(text.substring(0, range.first).trim().ifEmpty { null }, widget)
        }

        /** 找到最后一个从 `{"type"` 开始且括号闭合的片段。 */
        private fun block(text: String): IntRange? {
            var start = text.lastIndexOf("{\"type\"")
            while (start >= 0) {
                var depth = 0
                var quoted = false
                var escaped = false
                for (index in start until text.length) {
                    val char = text[index]
                    if (quoted) {
                        when {
                            escaped -> escaped = false
                            char == '\\' -> escaped = true
                            char == '"' -> quoted = false
                        }
                    } else when (char) {
                        '"' -> quoted = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) return start..index
                        }
                    }
                }
                start = text.lastIndexOf("{\"type\"", start - 1)
            }
            return null
        }

        fun parse(text: String?): LocalWidget? {
            if (text.isNullOrBlank()) return null
            val trimmed = text.trim()
            if (!trimmed.startsWith("{")) return null
            return try {
                val parser = JSONTokener(trimmed)
                val root = parser.nextValue() as? JSONObject ?: return null
                if (parser.nextClean() != 0.toChar()) return null
                when (root.optString("type")) {
                    "ask_user" -> choice(root)
                    "ask_input" -> input(root)
                    "quick_reply" -> quickReply(root)
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun options(value: org.json.JSONArray?): List<Option> {
            if (value == null || value.length() !in 1..6) return emptyList()
            return (0 until value.length()).mapNotNull { index ->
                val item = value.optJSONObject(index) ?: return@mapNotNull null
                val label = item.optString("label").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Option(item.optString("id").ifBlank { "o$index" }, label)
            }
        }

        private fun choice(root: JSONObject): Choice? {
            val question = root.optString("question").trim().takeIf { it.isNotEmpty() } ?: return null
            val items = options(root.optJSONArray("options"))
            if (items.size !in 2..4) return null
            return Choice(question, items, root.optBoolean("allowCustomInput", true))
        }

        private fun input(root: JSONObject): Input? {
            val question = root.optString("question").trim().takeIf { it.isNotEmpty() } ?: return null
            val raw = root.optJSONArray("fields") ?: return null
            if (raw.length() !in 1..4) return null
            val fields = (0 until raw.length()).mapNotNull { index ->
                val item = raw.optJSONObject(index) ?: return@mapNotNull null
                val key = item.optString("key").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                if (key !in setOf("amount", "category", "occurred", "title", "content", "note", "type")) return@mapNotNull null
                val kind = item.optString("kind", "text").takeIf { it in fieldKinds } ?: "text"
                val label = item.optString("label").trim().ifBlank { key }
                Field(key, label, kind, options(item.optJSONArray("options")))
            }
            if (fields.isEmpty()) return null
            return Input(question, fields)
        }

        private fun quickReply(root: JSONObject): QuickReply? {
            val items = options(root.optJSONArray("items"))
            if (items.size !in 2..4) return null
            return QuickReply(items)
        }
    }
}
