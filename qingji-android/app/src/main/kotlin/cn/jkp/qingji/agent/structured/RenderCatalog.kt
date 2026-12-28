package cn.jkp.qingji.agent.structured

import org.json.JSONArray
import org.json.JSONObject
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.CatalogCell
import cn.jkp.qingji.domain.structured.ViewKind

/**
 * 一次请求的只读目录，按会话、回合和请求隔离。模型只能引用这里已有的别名，
 * 展示正文只能引用 [values] 中本地已格式化的标量。
 */
data class RenderCatalog(
    val scope: String,
    val views: Map<String, CatalogView>,
    val values: Map<String, String> = emptyMap(),
    val suggestions: List<String> = emptyList(),
) {
    fun viewsFor(kind: ViewKind): List<CatalogView> = views.values.filter { kind in it.allows }

    fun columnsForTable(): List<String> = viewsFor(ViewKind.Table).flatMap { it.columns }.distinct()

    fun chartStyles(): Set<ChartStyle> = viewsFor(ViewKind.Chart).flatMap { it.styles }.toSet()

    /** 下发给模型的目录：只有别名、标签、组件、列名、图型与 values 别名，不含明细与原文。 */
    fun promptJson(): JSONObject = JSONObject()
        .put("scope", scope)
        .put("views", JSONObject().apply {
            views.toSortedMap().forEach { (alias, view) ->
                put(alias, JSONObject()
                    .put("label", view.label)
                    .put("allows", JSONArray(view.allows.map { it.wire }.sorted()))
                    .apply {
                        if (view.columns.isNotEmpty()) put("columns", JSONArray(view.columns))
                        if (view.styles.isNotEmpty()) put("styles", JSONArray(view.styles.map { it.wire }.sorted()))
                        view.unit?.let { put("unit", it) }
                    })
            }
        })
        .put("values", JSONArray(values.keys.sorted()))
        .put("suggestions", JSONArray(suggestions))

    /** 持久化用的完整目录，包含明细行与记录；只在本地存储，不下发模型。 */
    fun toLocalJson(): JSONObject = JSONObject()
        .put("scope", scope)
        .put("values", JSONObject().apply { values.toSortedMap().forEach { (key, text) -> put(key, text) } })
        .put("views", JSONObject().apply {
            views.toSortedMap().forEach { (alias, view) ->
                put(alias, JSONObject()
                    .put("label", view.label)
                    .put("allows", JSONArray(view.allows.map { it.wire }.sorted()))
                    .apply {
                        if (view.columns.isNotEmpty()) put("columns", JSONArray(view.columns))
                        if (view.styles.isNotEmpty()) put("styles", JSONArray(view.styles.map { it.wire }.sorted()))
                        view.unit?.let { put("unit", it) }
                        view.value?.let { put("value", it) }
                        if (view.rows.isNotEmpty()) put("rows", JSONArray(view.rows.map { row ->
                            JSONArray(row.map { cell ->
                                when (cell) {
                                    is CatalogCell.Text -> cell.text
                                    is CatalogCell.Amount -> cell.fen
                                }
                            })
                        }))
                        if (view.labels.isNotEmpty()) put("labels", JSONObject().apply {
                            view.labels.forEach { (key, label) -> put(key, label) }
                        })
                        if (view.formats.isNotEmpty()) put("formats", JSONObject().apply {
                            view.formats.forEach { (key, unit) -> put(key, unit) }
                        })
                        if (view.records.isNotEmpty()) put("records", JSONArray(view.records.map { record ->
                            JSONObject().put("id", record.id).put("kind", record.kind).put("title", record.title)
                                .apply { record.subtitle?.let { put("subtitle", it) } }
                        }))
                    })
            }
        })
        .put("suggestions", JSONArray(suggestions))

    companion object {
        fun parse(json: String): ParseResult<RenderCatalog> = RenderCatalogParser.parse(json)
    }
}
