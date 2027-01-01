package cn.jkp.qingji.ui.ideas

import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.components.deletion.QingjiDeleteButton
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.deletion.DeleteBar
import cn.jkp.qingji.ui.components.deletion.Header
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.components.deletion.Entry
import cn.jkp.qingji.ui.components.deletion.rememberDeletion
import cn.jkp.qingji.ui.components.deletion.Item
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.idea.addTagsToIdeas
import cn.jkp.qingji.data.idea.IdeaWithTags
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.components.QingjiSurface
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.barTitle
import cn.jkp.qingji.ui.theme.compactBarTitle
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import kotlinx.coroutines.flow.catch
import java.time.ZoneId
import cn.jkp.qingji.requireAppContainer

@Composable
fun IdeaScreen(
    modifier: Modifier = Modifier,
    suppliedRepository: IdeaRepository? = null,
    onClose: () -> Unit = {},
    openIdeaId: Long? = null,
    onOpenSearch: () -> Unit = {},
) {
    val container = requireAppContainer()
    val repo = suppliedRepository ?: container.ideas
    val selection = remember { Selection() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val state = remember(repo, scope) { IdeaState(repo, scope) }
    var readError by remember { mutableStateOf<String?>(null) }
    val tags by remember(repo) {
        repo.observeTags().catch { readError = "标签读取失败，请返回重试" }
    }.collectAsState(initial = emptyList())
    val ideas by remember(repo) {
        repo.observeIdeas("").catch { readError = "想法读取失败，请返回重试" }
    }.collectAsState(initial = null)
    val zone = remember { ZoneId.systemDefault() }
    val now = SystemTimeProvider.nowMillis()

    var editor by rememberSaveable { mutableStateOf(false) }
    var batchTagsOpen by rememberSaveable { mutableStateOf(false) }
    val deletion = rememberDeletion(repo.deletions, showSamples = !editor)
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var originalContent by rememberSaveable { mutableStateOf("") }
    var originalTitle by rememberSaveable { mutableStateOf("") }
    var originalTime by rememberSaveable { mutableLongStateOf(0L) }
    var originalTagIds by rememberSaveable { mutableStateOf<List<Long>>(emptyList()) }
    var saveCount by rememberSaveable { mutableIntStateOf(0) }

    fun setOriginal(item: IdeaWithTags?) {
        val idea = item?.idea
        editingId = idea?.id
        originalContent = idea?.content.orEmpty()
        originalTitle = idea?.title.orEmpty()
        originalTime = idea?.occurredTime ?: SystemTimeProvider.nowMillis()
        originalTagIds = item?.tags?.map { it.tagId }.orEmpty()
    }

    fun open(item: IdeaWithTags?) {
        setOriginal(item)
        saveCount = 0
        state.clearError()
        editor = true
    }

    // 从搜索结果按 ID 打开时只有这一条：关掉编辑器就回到搜索。
    fun closeEditor() {
        if (openIdeaId != null) onClose() else editor = false
    }
    var missing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openIdeaId) {
        val id = openIdeaId ?: return@LaunchedEffect
        val item = repo.findWithTags(id)
        if (item == null) missing = true else if (!editor) open(item)
    }

    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val showingList = !editor && openIdeaId == null

    Column(modifier.fillMaxWidth()) {
        if (selection.active) {
            selection.Header(remember(ideas) { ideas.orEmpty().mapTo(linkedSetOf()) { it.idea.id } })
        } else QingjiTopBar(
            title = "想法",
            titleStyle = if (showingList) MaterialTheme.typography.compactBarTitle else MaterialTheme.typography.barTitle,
            navigation = {
                QingjiBackButton {
                    if (backDispatcher != null) backDispatcher.onBackPressed() else onClose()
                }
            },
            actions = {
                if (showingList) {
                    selection.Entry(
                        enabled = !state.busy && !ideas.isNullOrEmpty(),
                        textStyle = MaterialTheme.typography.labelLarge,
                        label = "选择",
                    )
                }
                if (editor) editingId?.let { id ->
                    QingjiDeleteButton("删除想法", enabled = !state.busy) {
                        deletion.request(id, ::closeEditor)
                    }
                } else QingjiIconButton(ActionIcon.Search, "搜索想法", onClick = onOpenSearch)
            },
        )
        (readError ?: state.error)?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = QingjiSpacing.PageHorizontal, vertical = QingjiSpacing.GapSm))
        }
        if (missing) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.weight(1f))
                Text("想法不存在或已删除", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("返回搜索", fontWeight = SecondaryActionWeight) }
                Spacer(Modifier.weight(1f))
            }
        } else if (editor) {
            IdeaEditor(
                modifier = Modifier.weight(1f),
                isNew = editingId == null,
                originalContent = originalContent,
                originalTitle = originalTitle,
                originalTime = originalTime,
                originalTagIds = originalTagIds,
                saveCount = saveCount,
                tags = tags,
                busy = state.busy,
                onClose = ::closeEditor,
                onSave = { input ->
                    state.perform {
                        setOriginal(repo.saveWithTags(editingId, input))
                        saveCount++
                    }
                },
            )
        } else {
            Box(Modifier.weight(1f)) {
                Column(Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = QingjiSpacing.PageHorizontal, top = QingjiSpacing.GapSm, end = QingjiSpacing.PageHorizontal, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapMd),
                    ) {
                        when {
                            ideas == null -> item { Text("正在加载想法…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            ideas!!.isEmpty() -> item { IdeaEmpty() }
                            else -> items(ideas!!, key = { it.idea.id }) { item ->
                                selection.Item(item.idea.id, enabled = !state.busy, open = { open(item) }) {
                                    IdeaRow(item, now, zone, selected = it)
                                }
                            }
                        }
                    }
                }
                if (!selection.active) FloatingActionButton(
                    onClick = { if (!state.busy) open(null) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).size(52.dp)
                        .semantics { contentDescription = "新增想法" },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) { QingjiIcon(ActionIcon.Add) }
            }
        }
        selection.DeleteBar(deletion) {
            TextButton(
                onClick = { batchTagsOpen = true },
                enabled = !state.busy,
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text("加标签") }
        }
    }
    if (batchTagsOpen) {
        IdeaBatchTagSheet(
            tags = tags,
            busy = state.busy,
            onDismiss = { batchTagsOpen = false },
            onConfirm = { tagIds ->
                batchTagsOpen = false
                val ideaIds = selection.ids
                state.perform {
                    repo.addTagsToIdeas(tagIds, ideaIds)
                    selection.close()
                }
            },
        )
    }
}

@Composable
private fun IdeaEmpty() {
    QingjiSurface(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("还没有想法", style = MaterialTheme.typography.titleMedium)
        }
    }
}
