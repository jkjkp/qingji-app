package cn.jkp.qingji.domain.structured

/** 展示目录每张表或图可完整保存的最大行数。 */
internal const val MAX_VIEW_ROWS = 100

/** 目录视图允许的组件类型，与模型块 kind 对应但不包含纯排版组件。 */
enum class ViewKind(val wire: String) {
    Metric("metric"),
    Table("table"),
    Chart("chart"),
    RecordList("record_list"),
    Reference("reference"),
}

sealed interface CatalogCell {
    data class Text(val text: String) : CatalogCell
    data class Amount(val fen: Long) : CatalogCell
}

/** 记录列表与引用的一行摘要；只用于本地展示，目标存在性在打开时另行复查。 */
data class CatalogRecord(
    val id: Long,
    val kind: String,
    val title: String,
    val subtitle: String? = null,
)

/**
 * 单个只读视图。明细行只用于本地排版，下发给模型时被剔除；
 * 金额一律 Long 分，禁止浮点。
 */
data class CatalogView(
    val alias: String,
    val label: String,
    val allows: Set<ViewKind>,
    val columns: List<String> = emptyList(),
    val styles: Set<ChartStyle> = emptySet(),
    val unit: String? = null,
    val value: Long? = null,
    val rows: List<List<CatalogCell>> = emptyList(),
    val labels: Map<String, String> = emptyMap(),
    val formats: Map<String, String> = emptyMap(),
    val records: List<CatalogRecord> = emptyList(),
)

enum class ChartStyle(val wire: String) {
    Bar("bar"),
    Line("line"),
    Pie("pie"),
    Grouped("grouped"),
    Diverging("diverging"),
}
