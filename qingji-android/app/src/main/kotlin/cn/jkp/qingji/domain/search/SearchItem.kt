package cn.jkp.qingji.domain.search

/** 结果卡片的完整数据，摘要和高亮已在后台线程算好，界面只负责排版。 */
data class SearchItem(
    val kind: SearchKind,
    val id: Long,
    val title: String,
    val titleHighlights: List<IntRange>,
    val snippet: SearchText?,
    /** 原词没命中的同义词，用于“匹配：xx”说明。 */
    val matchedVia: String?,
    val dueDate: String?,
    val dueTime: String?,
    val completed: Boolean,
    val amountFen: Long,
    val income: Boolean,
    val refund: Boolean,
    val categoryName: String,
    val occurredAt: Long?,
    val tier: Int,
    val ideaTags: List<SearchTag> = emptyList(),
    val ledgerTitle: String? = null,
    val ledgerNote: String? = null,
    val categoryHighlights: List<IntRange> = emptyList(),
)

data class SearchTag(
    val id: Long,
    val name: String,
    val hidden: Boolean,
    val matched: Boolean = false,
)
