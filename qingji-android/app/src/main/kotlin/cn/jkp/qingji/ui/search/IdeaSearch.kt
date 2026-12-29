package cn.jkp.qingji.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.search.SearchRepository
import cn.jkp.qingji.domain.idea.ideaTimeLabel
import cn.jkp.qingji.domain.search.IdeaTagFilter
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchItem
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.components.IdeaPreview
import cn.jkp.qingji.ui.components.PreviewTag
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.QingjiSpacing
import kotlinx.coroutines.CancellationException
import java.time.ZoneId

/** 想法入口只查找和打开记录，和全局搜索共用查询、分页、详情及恢复逻辑。 */
@Composable
internal fun IdeaSearch(
    repository: SearchRepository,
    reload: Int,
    field: TextFieldState,
    filters: SearchFilters,
    onFilters: (SearchFilters) -> Unit,
    page: SearchResultsState,
    list: LazyListState,
    onOpen: (SearchItem) -> Unit,
    onRetry: () -> Unit,
    onMore: () -> Unit,
    widen: (() -> Unit)?,
) {
    var index by remember { mutableStateOf<SearchRepository.IdeaIndex?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(repository, reload) {
        failed = false
        try {
            index = repository.ideaIndex()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        }
    }
    var sheet by rememberSaveable { mutableStateOf(false) }
    val tags = checkNotNull(filters.ideaTags)
    val focus = LocalFocusManager.current
    fun openSheet() {
        focus.clearFocus()
        sheet = true
    }
    fun applyTags(next: IdeaTagFilter) = onFilters(filters.copy(ideaTags = next))
    fun clear() = field.clearText()
    val keyword = field.text.toString().trim()
    val data = index
    val matches = remember(data, keyword, tags) {
        if (keyword.isEmpty() || tags.untagged) emptyList()
        else data?.tags.orEmpty().filter { it.id !in tags.ids && it.name.contains(keyword, ignoreCase = true) }
            .sortedByDescending { it.name == keyword }
    }
    Column(Modifier.fillMaxSize()) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val tagLabel = when {
                tags.untagged -> "无标签"
                tags.ids.isEmpty() -> "标签"
                tags.ids.size > 1 -> "标签 · ${tags.ids.size}"
                else -> data?.tags?.find { it.id in tags.ids }?.name ?: "标签 1"
            }
            SearchChip(tagLabel, tags.active, ::openSheet,
                if (tags.active) ({ applyTags(IdeaTagFilter()) }) else null,
                Modifier.widthIn(max = 190.dp).keyboardTap(), compact = true)
            SearchTimeChip(filters.time, SearchKind.IDEA, { onFilters(filters.copy(time = it)) },
                Modifier.keyboardTap(), compact = true)
            if (!filters.isEmpty) TextButton(
                onClick = { onFilters(SearchFilters(ideaTags = IdeaTagFilter())) },
                modifier = Modifier.heightIn(min = 48.dp).keyboardTap(),
            ) { Text("重置") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                failed -> SearchErrorView("标签读取失败，请重试", onRetry)
                page.phase == SearchPhase.Error -> SearchErrorView(page.error, onRetry)
                data?.empty == true && widen == null -> EmptyIdeas()
                page.phase == SearchPhase.Idle -> if (data != null) {
                    IdeaShortcuts(data, ::openSheet, onFilters)
                }
                page.phase == SearchPhase.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> {
                    val now = requireAppContainer().timeProvider.nowMillis()
                    val zone = remember { ZoneId.systemDefault() }
                    ScopedResults("想法", "ideaResults", page, list, onOpen, onMore, flat = widen != null,
                        suggestions = if (matches.isEmpty() || field.composition != null) null else {
                            {
                                RelatedTags(matches) {
                                    applyTags(tags.toggle(it))
                                    clear()
                                }
                            }
                        },
                        empty = {
                            SearchEmpty("想法", filters.isEmpty, ::clear) {
                                if (widen != null) TextButton(onClick = widen) { Text("搜索全部类型") }
                                if (tags.active) TextButton(onClick = { applyTags(IdeaTagFilter()) }) {
                                    Text("移除标签条件")
                                }
                                if (filters.time != null) TextButton(onClick = { onFilters(filters.copy(time = null)) }) {
                                    Text("移除时间条件")
                                }
                            }
                        },
                    ) { item ->
                        if (widen != null) SearchResultRow(item, false, now) else {
                            val snippet = checkNotNull(item.snippet)
                            val matched = MaterialTheme.colorScheme.tertiary
                            IdeaPreview(
                                ideaTimeLabel(checkNotNull(item.occurredAt), now, zone),
                                item.ideaTags.map { PreviewTag(it.name, if (it.hidden) "（已隐藏）" else "", it.matched) },
                                highlighted(snippet.text, snippet.highlights, matched),
                                title = item.title.takeIf { it.isNotBlank() }
                                    ?.let { highlighted(it, item.titleHighlights, matched) },
                            )
                        }
                    }
                }
            }
        }
    }
    if (sheet && data != null) IdeaTagFilterSheet(data, tags, onDismiss = { sheet = false }) {
        applyTags(it)
        sheet = false
    }
}

@Composable
private fun EmptyIdeas() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("还没有记录想法", style = MaterialTheme.typography.titleMedium)
        Text("记录一些想法后再来搜索", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
