package cn.jkp.qingji.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.search.IdeaTagCount
import cn.jkp.qingji.data.search.SearchRepository.IdeaIndex
import cn.jkp.qingji.domain.search.IdeaTagFilter
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.TimePreset
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.KeyboardTap
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata

private val IdeaTagCount.label get() = name + if (hidden) "（已隐藏）" else ""

@Composable
internal fun IdeaShortcuts(data: IdeaIndex, onAll: () -> Unit, onApply: (SearchFilters) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = QingjiSpacing.PageHorizontal).padding(bottom = 24.dp),
    ) {
        val popular = remember(data) { data.tags.filterNot { it.hidden }.take(10) }
        if (popular.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("按标签查找", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = onAll, modifier = Modifier.keyboardTap()) {
                    Text("全部标签", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    QingjiChevron(Modifier.size(16.dp))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp), maxLines = 2) {
                popular.forEach { tag ->
                    SearchShortcut(tag.name, qingjiChipColors(tag.name)) { onApply(SearchFilters(ideaTags = IdeaTagFilter(setOf(tag.id)))) }
                }
            }
        }
        Text("快捷查找", Modifier.padding(top = 20.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(TimePreset.TODAY, TimePreset.THIS_WEEK, TimePreset.THIS_MONTH).forEach { preset ->
                SearchShortcut(preset.label) { onApply(SearchFilters(time = TimeFilter(preset), ideaTags = IdeaTagFilter())) }
            }
            SearchShortcut("无标签") { onApply(SearchFilters(ideaTags = IdeaTagFilter(untagged = true))) }
        }
    }
}

@Composable
internal fun RelatedTags(tags: List<IdeaTagCount>, onPick: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("相关标签", style = MaterialTheme.typography.labelLarge)
        tags.take(10).forEach { tag -> SearchShortcut(tag.label, qingjiChipColors(tag.name)) { onPick(tag.id) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IdeaTagFilterSheet(
    data: IdeaIndex,
    initial: IdeaTagFilter,
    onDismiss: () -> Unit,
    onDone: (IdeaTagFilter) -> Unit,
) {
    var draft by rememberSaveable(stateSaver = FiltersSaver) { mutableStateOf(SearchFilters(ideaTags = initial)) }
    val selection = checkNotNull(draft.ideaTags)
    var query by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val matches = remember(data, query) { data.tags.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    LaunchedEffect(query) { list.scrollToItem(0) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = MaterialTheme.colorScheme.surface, dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = QingjiSpacing.PageHorizontal)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text("选择标签", style = MaterialTheme.typography.titleMedium)
                }
                TextButton(onClick = { onDone(selection) }, modifier = Modifier.keyboardTap()) { Text("完成") }
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "搜索标签" }.dismissKeyboardOutside(),
                placeholder = { Text("搜索标签") }, shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                trailingIcon = if (query.isEmpty()) null else {
                    { QingjiIconButton(ActionIcon.Close, "清空搜索", Modifier.keyboardTap(KeyboardTap.KeepAndExecute)) { query = "" } }
                },
            )
            Text(if (selection.ids.size > 1) "同时包含已选的 ${selection.ids.size} 个标签" else "选择多个标签时，想法需同时包含这些标签",
                Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), state = list,
                contentPadding = PaddingValues(bottom = 16.dp)) {
                if (query.isBlank()) item(key = "untagged") {
                    TagOption("无标签", data.untagged, selection.untagged) {
                        draft = draft.copy(ideaTags = IdeaTagFilter(untagged = !selection.untagged))
                    }
                }
                if (matches.isEmpty() && query.isNotBlank()) item {
                    Text("没有匹配的标签", Modifier.padding(vertical = 16.dp))
                }
                items(matches, key = { it.id }) { tag ->
                    TagOption(tag.label, tag.total, tag.id in selection.ids, tag) {
                        draft = draft.copy(ideaTags = selection.toggle(tag.id))
                        query = ""
                    }
                }
            }
        }
    }
}

@Composable
private fun TagOption(label: String, total: Int, selected: Boolean, tag: IdeaTagCount? = null, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).keyboardTap(KeyboardTap.KeepAndExecute)
        .toggleable(selected, role = Role.Checkbox) { toggle() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Checkbox(checked = selected, onCheckedChange = null)
        if (tag != null) Spacer(Modifier.size(16.dp).background(qingjiChipColors(tag.name).container, CircleShape))
        Text(label, Modifier.weight(1f).padding(vertical = 6.dp), style = MaterialTheme.typography.bodyLarge)
        Text(total.toString(), style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
