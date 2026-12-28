package cn.jkp.qingji.domain

internal enum class DeleteKind(val label: String, val unit: String) {
    Task("待办", "项"), Ledger("账目", "笔"), Idea("想法", "条"),
    Category("类别", "个"), Tag("标签", "个"),
}

internal typealias UndoDeletion = suspend () -> Unit

/** 确认动作绑定预览的快照，禁止在确认时重新计算“全选”。 */
internal data class DeletePlan(
    val kind: DeleteKind,
    val count: Int,
    val samples: List<String>,
    val impact: String,
    val confirm: suspend () -> UndoDeletion,
)

internal fun interface DeleteStore {
    suspend fun prepare(ids: Set<Long>): DeletePlan
}

internal fun taskImpact(repeating: Int): String = if (repeating > 0)
    "包含 ${repeating} 项重复待办。将删除整条重复规则，停止后续重复并取消相关提醒。"
else "删除后将取消相关提醒。"
