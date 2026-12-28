package cn.jkp.qingji.ui.search

import androidx.compose.runtime.saveable.listSaver
import cn.jkp.qingji.domain.search.IdeaTagFilter
import cn.jkp.qingji.domain.search.AmountRange
import cn.jkp.qingji.domain.search.LedgerFlow
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.TimePreset
import cn.jkp.qingji.domain.search.TodoStatus
import java.time.LocalDate

internal enum class SearchPhase { Idle, Loading, Refreshing, Results, Empty, Error }

internal val KindsSaver = listSaver<Set<SearchKind>, String>(
    save = { it.map(SearchKind::name) },
    restore = { names -> names.mapNotNull { name -> SearchKind.entries.firstOrNull { it.name == name } }.toSet() },
)

internal val FiltersSaver = listSaver<SearchFilters, String>(
    save = { f ->
        listOf(
            f.time?.preset?.name.orEmpty(),
            f.time?.customStart?.toString().orEmpty(),
            f.time?.customEnd?.toString().orEmpty(),
            f.todoStatus?.name.orEmpty(),
            f.flow?.name.orEmpty(),
            f.amount?.minFen?.toString().orEmpty(),
            f.amount?.maxFen?.toString().orEmpty(),
            f.ideaTags?.untagged?.toString().orEmpty(),
            f.ideaTags?.ids?.joinToString(",").orEmpty(),
            f.noDeadline.toString(),
        )
    },
    restore = { values ->
        fun part(index: Int) = values.getOrNull(index).orEmpty()
        SearchFilters(
            time = part(0).takeIf { it.isNotEmpty() }?.let { name ->
                TimeFilter(
                    preset = TimePreset.entries.first { it.name == name },
                    customStart = part(1).takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
                    customEnd = part(2).takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
                )
            },
            ideaTags = part(7).toBooleanStrictOrNull()?.let { untagged ->
                IdeaTagFilter(part(8).split(",").mapNotNull(String::toLongOrNull).toSet(), untagged)
            },
            noDeadline = part(9).toBoolean(),
            todoStatus = part(3).takeIf { it.isNotEmpty() }?.let { name -> TodoStatus.entries.first { it.name == name } },
            flow = part(4).takeIf { it.isNotEmpty() }?.let { name -> LedgerFlow.entries.first { it.name == name } },
            amount = if (part(5).isEmpty() && part(6).isEmpty()) null
            else AmountRange(part(5).toLongOrNull(), part(6).toLongOrNull()),
        )
    },
)

/** 「空输入时的示例」到类型与筛选条件的纯映射，供页面套用与单测共用。 */
internal fun exampleSelection(example: SearchExample): Pair<Set<SearchKind>, SearchFilters> {
    val kinds = when (example) {
        SearchExample.WEEK_LEDGER, SearchExample.MONTH_EXPENSE -> setOf(SearchKind.LEDGER)
        SearchExample.OPEN_TODOS -> setOf(SearchKind.TODO)
        SearchExample.WEEK_IDEAS -> setOf(SearchKind.IDEA)
    }
    val filters = when (example) {
        SearchExample.WEEK_LEDGER -> SearchFilters(time = TimeFilter(TimePreset.THIS_WEEK))
        SearchExample.OPEN_TODOS -> SearchFilters(todoStatus = TodoStatus.OPEN)
        SearchExample.MONTH_EXPENSE -> SearchFilters(
            time = TimeFilter(TimePreset.THIS_MONTH), flow = LedgerFlow.EXPENSE,
        )
        SearchExample.WEEK_IDEAS -> SearchFilters(time = TimeFilter(TimePreset.THIS_WEEK), ideaTags = IdeaTagFilter())
    }
    return kinds to filters
}

/** 切换范围时保留时间。冲突条件只在用户确认后才调用此转换。 */
internal fun SearchFilters.forScope(kind: SearchKind?): SearchFilters = when (kind) {
    SearchKind.TODO -> SearchFilters(time, todoStatus, noDeadline = noDeadline)
    SearchKind.LEDGER -> SearchFilters(time, flow = flow, amount = amount)
    SearchKind.IDEA -> SearchFilters(time, ideaTags = ideaTags ?: IdeaTagFilter())
    null -> copy(ideaTags = ideaTags?.takeIf { it.active })
}

/** 当前筛选条件限制了哪些搜索类型：这些类型仍显示但置灰，可点开确认移除条件。 */
internal fun blockedKinds(filters: SearchFilters): Set<SearchKind> = when {
    filters.ideaTags?.active == true -> setOf(SearchKind.TODO, SearchKind.LEDGER)
    filters.todoOnly -> SearchKind.entries.filter { it != SearchKind.TODO }.toSet()
    filters.ledgerOnly -> SearchKind.entries.filter { it != SearchKind.LEDGER }.toSet()
    else -> emptySet()
}

/** 条件已实质限制结果类型、但类型条仍显示「全部」时的提示文案。 */
internal fun filterHint(kinds: Set<SearchKind>, filters: SearchFilters): String? = when {
    kinds.isEmpty() && filters.ideaTags?.active == true -> "已按标签筛选，只显示想法"
    kinds.isEmpty() && filters.todoOnly -> "已按待办条件筛选，只显示待办"
    kinds.isEmpty() && filters.ledgerOnly -> "已按账目条件筛选，只显示账目"
    else -> null
}
