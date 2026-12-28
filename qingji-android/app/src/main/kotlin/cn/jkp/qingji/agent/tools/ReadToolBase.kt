package cn.jkp.qingji.agent.tools

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val LIMIT = 20
internal const val HANDLE = "result_handle"

internal abstract class ReadTool(
    override val label: String,
    override val description: String,
    fields: List<String>,
    private val required: List<String> = emptyList(),
) : Tool {
    private val keys = fields + HANDLE
    override val schema = JSONObject().put("type", "object").put("additionalProperties", false)
        .put("required", JSONArray(required)).put("properties", JSONObject().apply {
            keys.forEach { put(it, JSONObject().put("type", "string")) }
        })

    override fun validate(args: JSONObject) {
        require(required.all(args::has))
        args.keys().forEach { key ->
            require(key in keys && args.get(key) is String && args.getString(key).isNotBlank())
        }
        if (args.has(HANDLE) && label != "query_ledger") {
            val n = offset(args)
            require(n in 0..Int.MAX_VALUE - LIMIT && n % LIMIT == 0 && args.getString(HANDLE) == handle(args, n))
        }
    }

    private fun handle(args: JSONObject, n: Int): String {
        val query = keys.filterNot { it == HANDLE }.map { args.optString(it) }
        return "$label-${query.hashCode()}:$n"
    }

    protected fun offset(args: JSONObject) = if (!args.has(HANDLE)) 0 else
        args.getString(HANDLE).substringAfterLast(':').toInt()

    protected fun page(args: JSONObject, rows: List<JSONObject>): JSONObject {
        val summaryOnly = !args.has(HANDLE) && rows.size > LIMIT
        val visible = if (summaryOnly) emptyList() else rows.take(LIMIT)
        return JSONObject().put("coverage", if (summaryOnly) "summary" else if (args.has(HANDLE) || rows.size > LIMIT) "page" else "complete")
            .put("items", JSONArray(visible)).put("refs", JSONArray(visible.map {
            JSONObject().put("kind", it.getString("kind")).put("id", it.getLong("id"))
        })).apply {
            if (rows.size>LIMIT) put("count_at_least",offset(args)+rows.size)
            else put("count",offset(args)+rows.size)
            if (rows.size > LIMIT) put(HANDLE, handle(args, if (summaryOnly) 0 else offset(args) + LIMIT))
        }
    }
}

internal fun row(kind: String, id: Long, title: String) =
    JSONObject().put("kind", kind).put("id", id).put("title", title)

internal fun parseDate(raw: String): LocalDate = LocalDate.parse(raw).also {
    require(it.year in 1..9999)
}

internal fun dateWindow(args: JSONObject, zone: ZoneId): Pair<Long, Long> {
    val start = parseDate(args.getString("start"))
    val end = parseDate(args.getString("end"))
    require(!end.isBefore(start))
    return start.atStartOfDay(zone).toInstant().toEpochMilli() to end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

internal fun optionalWindow(args: JSONObject): Pair<LocalDate?, LocalDate?> {
    val start = args.optString("start").takeIf { it.isNotBlank() }?.let(::parseDate)
    val end = args.optString("end").takeIf { it.isNotBlank() }?.let(::parseDate)
    if (start != null && end != null) require(!end.isBefore(start))
    return start to end
}

internal fun epochDate(millis: Long, zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
