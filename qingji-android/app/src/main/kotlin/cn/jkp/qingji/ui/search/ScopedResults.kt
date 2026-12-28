package cn.jkp.qingji.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.search.SearchItem
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata

/** 结果只支持打开详情，混合类型的记录 ID 可能相同。 */
@Composable
internal fun ScopedResults(
    kind: String,
    tag: String,
    page: SearchResultsState,
    list: LazyListState,
    onOpen: (SearchItem) -> Unit,
    onMore: () -> Unit,
    flat: Boolean = false,
    suggestions: (@Composable () -> Unit)? = null,
    empty: @Composable () -> Unit,
    card: @Composable (SearchItem) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize().testTag(tag), state = list,
        contentPadding = PaddingValues(horizontal = QingjiSpacing.PageHorizontal, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (flat) 0.dp else 8.dp),
    ) {
        if (suggestions != null) item(key = "related") { suggestions() }
        if (page.results.isEmpty()) item(key = "empty") { empty() }
        else item(key = "count") {
            Text(if (kind == "记录") "共 ${page.total} 条" else "找到 ${page.total} 条$kind", Modifier.padding(vertical = 4.dp),
                style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(page.results, key = { if (flat) "${it.kind.name}-${it.id}" else it.id }) { item ->
            Column(Modifier.fillMaxWidth().keyboardTap().clickable { onOpen(item) }) {
                card(item)
                item.matchedVia?.let { Text("匹配：$it", style = MaterialTheme.typography.metadata) }
                if (flat) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
        if (page.moreFailed) item {
            TextButton(onClick = onMore) { Text("加载失败，重试") }
        }
    }
    RefreshIndicator(page.phase == SearchPhase.Refreshing || page.loadingMore)
}

@Composable
internal fun SearchEmpty(
    kind: String,
    keywordOnly: Boolean,
    clear: () -> Unit,
    conflict: String? = null,
    actions: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (conflict == null) "没有找到相关$kind" else "筛选条件冲突", style = MaterialTheme.typography.titleMedium)
        if (keywordOnly || conflict != null) {
            Text(conflict ?: "换个关键词试试", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (keywordOnly) TextButton(onClick = clear) { Text("清空关键词") }
        actions()
    }
}
