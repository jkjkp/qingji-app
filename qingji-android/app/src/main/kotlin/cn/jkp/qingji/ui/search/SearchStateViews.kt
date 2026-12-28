package cn.jkp.qingji.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.R
import cn.jkp.qingji.domain.search.LedgerFlow
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchItem
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.TimePreset
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.QingjiSpacing

@Composable
internal fun SearchErrorView(message: String?, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(QingjiSpacing.PageHorizontal),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("搜索失败", style = MaterialTheme.typography.titleMedium)
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
        TextButton(onClick = onRetry) { Text("重试") }
    }
}

@Composable
internal fun GlobalResults(
    field: TextFieldState,
    kind: SearchKind?,
    filters: SearchFilters,
    apply: (SearchFilters) -> Unit,
    page: SearchResultsState,
    list: LazyListState,
    open: (SearchItem) -> Unit,
    retry: () -> Unit,
    more: () -> Unit,
    widen: (() -> Unit)?,
    pick: (SearchExample) -> Unit,
) {
    SearchFilterRow(filters, kind, apply)
    Box(Modifier.fillMaxSize()) {
        when (page.phase) {
            SearchPhase.Idle -> if (kind == null) SearchExamples(pick) else LedgerShortcuts(apply)
            SearchPhase.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            SearchPhase.Error -> SearchErrorView(page.error, retry)
            else -> ScopedResults(kind?.label ?: "记录", "globalResults", page, list, open, more,
                flat = true, empty = {
                    SearchEmpty(kind?.label ?: "记录", filters.isEmpty, { field.clearText() }) {
                        if (filters.time != null) TextButton(onClick = { apply(filters.copy(time = null)) }) {
                            Text("去掉时间条件")
                        }
                        if (filters.flow != null) TextButton(onClick = { apply(filters.copy(flow = null)) }) {
                            Text("去掉收支条件")
                        }
                        if (filters.amount != null) TextButton(onClick = { apply(filters.copy(amount = null)) }) {
                            Text("去掉金额条件")
                        }
                        if (widen != null) TextButton(onClick = widen) { Text("搜索全部类型") }
                    }
                }) { item -> SearchResultRow(item, showKind = kind == null) }
        }
    }
}

internal enum class SearchExample(val label: String, val icon: Int) {
    WEEK_LEDGER("本周账目", R.drawable.ic_calendar),
    OPEN_TODOS("未完成待办", R.drawable.ic_tasks),
    MONTH_EXPENSE("本月支出", R.drawable.ic_ledger),
    WEEK_IDEAS("本周想法", R.drawable.ic_idea),
}

@Composable
private fun Shortcuts(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = QingjiSpacing.PageHorizontal).padding(top = 12.dp, bottom = 24.dp)) {
        Text("快捷查找", Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.labelLarge)
        content()
    }
}

@Composable
private fun SearchExamples(pick: (SearchExample) -> Unit) = Shortcuts {
    SearchExample.entries.forEach { example ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).keyboardTap()
                .clickable(role = Role.Button) { pick(example) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(painterResource(example.icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(example.label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun LedgerShortcuts(apply: (SearchFilters) -> Unit) = Shortcuts {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        fun pick(time: TimePreset, flow: LedgerFlow) = apply(SearchFilters(time = TimeFilter(time), flow = flow))
        SearchShortcut("今日支出") { pick(TimePreset.TODAY, LedgerFlow.EXPENSE) }
        SearchShortcut("本周支出") { pick(TimePreset.THIS_WEEK, LedgerFlow.EXPENSE) }
        SearchShortcut("本月支出") { pick(TimePreset.THIS_MONTH, LedgerFlow.EXPENSE) }
        SearchShortcut("本月收入") { pick(TimePreset.THIS_MONTH, LedgerFlow.INCOME) }
        SearchShortcut("本月退款") { pick(TimePreset.THIS_MONTH, LedgerFlow.REFUND) }
    }
}
