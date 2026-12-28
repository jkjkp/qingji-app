package cn.jkp.qingji.data.activity

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 只存时间线需要的片段。金额用有符号的分，标签保留当时名称。 */
data class ActivitySnapshot(
    val title: String,
    val detail: String = "",
    val amountFen: Long? = null,
    val labels: List<String> = emptyList(),
    val changes: List<String> = emptyList(),
) {
    internal fun encode(): String = JSONObject()
        .put("title", title).put("detail", detail).put("amount", amountFen)
        .put("labels", JSONArray(labels)).put("changes", JSONArray(changes)).toString()

    companion object {
        internal fun decode(raw: String): ActivitySnapshot {
            val json = JSONObject(raw)
            fun list(key: String) = json.getJSONArray(key).let { array ->
                List(array.length()) { array.getString(it) }
            }
            return ActivitySnapshot(
                json.getString("title"), json.optString("detail"),
                if (json.isNull("amount")) null else json.getLong("amount"),
                list("labels"), list("changes"),
            )
        }
    }
}

internal fun String.excerpt(limit: Int = 96): String {
    val text = trim()
    // 最多扫描两个 UTF-16 单元/码点，不能截断 emoji 的代理对。
    val prefixLength = minOf(text.length, limit * 2)
    val count = minOf(limit, text.codePointCount(0, prefixLength))
    val end = text.offsetByCodePoints(0, count)
    return text.substring(0, end).replace('\n', ' ').replace('\r', ' ') + if (end < text.length) "…" else ""
}

private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
internal fun activityStamp(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(stamp)

internal fun MutableList<String>.change(field: String, before: String?, after: String?) {
    if (before == after) return
    val from = before?.excerpt(36) ?: "无"
    val to = after?.excerpt(36) ?: "无"
    // 长文的差异可能在摘要之外，不能把相同片段显示为前后变化。
    add(if (from == to) "已修改$field" else "$field  $from → $to")
}
