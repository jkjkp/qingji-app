package cn.jkp.qingji.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchItem
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchQuery
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.navigation.RecordTarget
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata

/** 三个入口共用输入、筛选、分页与详情返回。只有「我的」允许切换范围。 */
@Composable
fun SearchScreen(
    modifier: Modifier = Modifier,
    onClose: () -> Unit = {},
    detailHost: @Composable (RecordTarget, onClose: () -> Unit) -> Unit = { _, _ -> },
    initialKind: SearchKind? = null,
    locked: Boolean = false,
) {
    val repository = requireAppContainer().search
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val field = rememberTextFieldState()
    var kinds by rememberSaveable(stateSaver = KindsSaver) {
        mutableStateOf(setOfNotNull(initialKind))
    }
    var filters by rememberSaveable(stateSaver = FiltersSaver) {
        mutableStateOf(SearchFilters().forScope(initialKind))
    }
    var blockedKind by remember { mutableStateOf<SearchKind?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var detailKind by rememberSaveable { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable { mutableLongStateOf(-1L) }
    val selected = kinds.singleOrNull()
    val kind = selected ?: filters.allowedKinds().singleOrNull()
    val text = field.text.toString().trim()
    val query = remember(text, kinds, filters) {
        SearchQuery(text, kinds, filters, matchIdeaTags = kind == null && text.isNotBlank())
    }
    val composing = field.composition != null
    val list = rememberSaveable(query, saver = LazyListState.Saver) { LazyListState() }
    var loaded by rememberSaveable(query) { mutableIntStateOf(0) }
    // 分区使用不同的展示字段。切换时立即丢弃旧结果，避免旧分页被新分类渲染。
    val page = remember(repository, kind) {
        SearchResultsState(repository, scope, query, loaded)
    }
    LaunchedEffect(page.results.size, page.phase, query) {
        if (page.isLoaded(query)) loaded = page.results.size
    }
    LaunchedEffect(page) {
        val changes = when (kind) {
            SearchKind.IDEA -> repository.ideaChanges
            SearchKind.TODO -> repository.taskChanges
            else -> repository.changes
        }
        changes.collect { page.invalidateCounts(); reload++ }
    }
    LaunchedEffect(query, composing, reload) {
        if (!composing) page.refresh(query)
    }
    LaunchedEffect(list, query, page.results.size, page.total, page.phase) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last -> if (last >= page.results.size - 5) page.loadMore(query) }
    }

    var autoFocused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!autoFocused && text.isEmpty() && detailKind == null) {
            autoFocused = true
            focusRequester.requestFocus()
        }
    }
    val target = detailKind?.let { RecordTarget.fromKind(it, detailId) }
    if (target != null) {
        detailHost(target) {
            detailKind = null
            detailId = -1L
            page.invalidateCounts()
            reload++
        }
        return
    }

    fun select(next: SearchKind?) {
        filters = filters.forScope(next)
        kinds = setOfNotNull(next)
    }
    val apply: (SearchFilters) -> Unit = { filters = it.forScope(selected) }
    val open: (SearchItem) -> Unit = { detailKind = it.kind.name; detailId = it.id }
    val retry = { reload++; Unit }
    val more = { page.retryMore(query) }
    val widen: (() -> Unit)? = if (locked || kind == null) null else ({
        kinds = emptySet()
        filters = SearchFilters(time = filters.time)
    })
    Column(modifier.fillMaxSize()) {
        ScopedSearchBar(field, focusRequester, onClose,
            onSubmit = { page.skipDebounce(query.text); reload++; keyboard?.hide() },
            placeholder = when (selected) {
                SearchKind.TODO -> "搜索待办标题或备注"
                SearchKind.LEDGER -> "搜索账目标题、备注或类别"
                SearchKind.IDEA -> "搜索想法标题、内容或标签"
                null -> "搜索待办、账目、想法"
            })
        if (!locked) {
            SearchKindTabs(kinds, blockedKinds(filters), ::select, { blockedKind = it })
            filterHint(kinds, filters)?.let {
                Text(it, Modifier.padding(start = QingjiSpacing.PageHorizontal, top = QingjiSpacing.GapSm),
                    style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        when (kind) {
            SearchKind.TODO -> TaskSearch(field, filters, apply, page, list, open, retry, more, widen)
            SearchKind.IDEA -> IdeaSearch(repository, reload, field, filters, apply, page, list, open, retry, more, widen)
            else -> GlobalResults(field, kind, filters, apply, page, list, open, retry, more, widen) { example ->
                val (range, conditions) = exampleSelection(example)
                kinds = range
                filters = conditions
            }
        }
    }
    blockedKind?.let { next ->
        BlockedKindDialog(next, requireNotNull(kind), onDismiss = { blockedKind = null }) {
            select(next)
            blockedKind = null
        }
    }
}
