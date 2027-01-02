package cn.jkp.qingji.ui.labels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.rememberAppContainer
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.deletion.Entry
import cn.jkp.qingji.ui.components.deletion.Header
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.components.deletion.rememberDeletion
import cn.jkp.qingji.ui.components.labels.LabelItem
import cn.jkp.qingji.ui.components.labels.LabelManagerPane
import cn.jkp.qingji.ui.components.labels.LabelNameDialog
import cn.jkp.qingji.ui.components.labels.LabelRenameDialogs
import cn.jkp.qingji.ui.components.labels.rememberLabelRenameFlow
import cn.jkp.qingji.data.idea.IdeaRepository
import cn.jkp.qingji.data.idea.addTagToIdeas
import cn.jkp.qingji.data.idea.mergeTag
import cn.jkp.qingji.data.idea.observeTagUsage
import cn.jkp.qingji.data.idea.purgeTag
import cn.jkp.qingji.data.idea.removeTagFromIdeas
import cn.jkp.qingji.data.idea.restoreDeletedTag
import cn.jkp.qingji.data.ledger.LedgerRepository
import cn.jkp.qingji.data.ledger.mergeCategory
import cn.jkp.qingji.data.ledger.observeCategoryUsage
import cn.jkp.qingji.data.ledger.purgeCategory
import cn.jkp.qingji.data.ledger.restoreDeletedCategory
import cn.jkp.qingji.ui.navigation.RecordTarget
import cn.jkp.qingji.ui.theme.QingjiSpacing
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf

/** 统一标签管理页的两个分区。 */
enum class LabelTab { Idea, Category }

/**
 * 我的 → 标签：想法标签与记账类别共用一个管理页，页内两分区。
 * 界面与规则来自共享的 LabelManagerPane，数据仍分别落在两套领域存储上。
 */
@Composable
fun LabelScreen(
    modifier: Modifier = Modifier,
    initialTab: LabelTab = LabelTab.Idea,
    suppliedIdeaRepository: IdeaRepository? = null,
    suppliedLedgerRepository: LedgerRepository? = null,
    detailHost: @Composable (RecordTarget, () -> Unit) -> Unit = { _, _ -> },
    onClose: () -> Unit = {},
) {
    val container = rememberAppContainer()
    val ideaRepo = suppliedIdeaRepository ?: requireNotNull(container) { "缺少依赖容器" }.ideas
    val ledgerRepo = suppliedLedgerRepository ?: requireNotNull(container) { "缺少依赖容器" }.ledger
    val scope = rememberCoroutineScope()
    val state = remember(scope) { LabelActionState(scope) }
    var tabIndex by rememberSaveable(initialTab) { mutableIntStateOf(if (initialTab == LabelTab.Category) 1 else 0) }
    var detailTagId by rememberSaveable { mutableLongStateOf(0L) }
    var detailCategoryId by rememberSaveable { mutableLongStateOf(0L) }
    var readError by remember { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var addText by remember { mutableStateOf("") }
    var showDeleted by rememberSaveable { mutableStateOf(false) }
    val detailRename = rememberLabelRenameFlow()

    val ideaSelection = remember { Selection() }
    val ledgerSelection = remember { Selection() }
    val ideaDeletion = rememberDeletion(ideaRepo.labelDeletions)
    val ledgerDeletion = rememberDeletion(ledgerRepo.labelDeletions)

    val loadedTags by remember(ideaRepo) {
        ideaRepo.observeTags().catch { readError = "标签读取失败，请返回重试" }
    }.collectAsState(initial = null)
    val ideaUsage by remember(ideaRepo) {
        ideaRepo.observeTagUsage().catch { readError = "标签读取失败，请返回重试" }
    }.collectAsState(initial = emptyMap())
    val ideas by remember(ideaRepo) {
        ideaRepo.observeIdeas("").catch { readError = "想法读取失败，请返回重试" }
    }.collectAsState(initial = null)
    val loadedCategories by remember(ledgerRepo) {
        ledgerRepo.observeCategories().catch { readError = "类别读取失败，请返回重试" }
    }.collectAsState(initial = null)
    val categoryUsage by remember(ledgerRepo) {
        ledgerRepo.observeCategoryUsage().catch { readError = "类别读取失败，请返回重试" }
    }.collectAsState(initial = emptyMap())
    val categoryEntries by remember(ledgerRepo, detailCategoryId) {
        if (detailCategoryId == 0L) flowOf(emptyList())
        else ledgerRepo.observeCategoryEntries(detailCategoryId).catch { readError = "账目读取失败，请返回重试" }
    }.collectAsState(initial = emptyList())

    val tags = loadedTags.orEmpty()
    val categories = loadedCategories.orEmpty()
    val ideaItems = remember(tags, ideaUsage) {
        tags.filter { !it.isDeleted }.map { LabelItem(it.id, it.name, ideaUsage[it.id] ?: 0) }
            .sortedWith(compareByDescending<LabelItem> { it.usage }.thenBy { it.id })
    }
    val deletedTags = remember(tags, ideaUsage) {
        tags.filter { it.isDeleted }.map { LabelItem(it.id, it.name, ideaUsage[it.id] ?: 0) }.sortedBy { it.id }
    }
    val categoryItems = remember(categories, categoryUsage) {
        categories.filter { !it.isDeleted }.map { LabelItem(it.id, it.name, categoryUsage[it.id] ?: 0) }
    }
    val deletedCategories = remember(categories, categoryUsage) {
        categories.filter { it.isDeleted }.map { LabelItem(it.id, it.name, categoryUsage[it.id] ?: 0) }
    }
    val detailTag = tags.firstOrNull { it.id == detailTagId && !it.isDeleted }
    val detailCategory = categories.firstOrNull { it.id == detailCategoryId && !it.isDeleted }
    LaunchedEffect(detailTagId, loadedTags) {
        if (loadedTags != null && detailTagId != 0L && detailTag == null) detailTagId = 0L
    }
    LaunchedEffect(detailCategoryId, loadedCategories) {
        if (loadedCategories != null && detailCategoryId != 0L && detailCategory == null) detailCategoryId = 0L
    }
    val paneTexts = if (tabIndex == 0) IdeaLabelTexts else LedgerLabelTexts
    val deletedItems = if (tabIndex == 0) deletedTags else deletedCategories

    // 单条记录关闭后回到原分组和滚动位置，换分组时重新开始。
    val members = key(detailTagId, detailCategoryId) { rememberLazyListState() }
    var recordId by rememberSaveable(detailTagId, detailCategoryId) { mutableLongStateOf(0L) }
    Column(modifier.fillMaxWidth()) {
        if (recordId != 0L) {
            BackHandler { recordId = 0L }
            val target = if (detailTagId != 0L) RecordTarget.Idea(recordId) else RecordTarget.Ledger(recordId)
            detailHost(target) { recordId = 0L }
        } else if (showDeleted) {
            DeletedLabelsPage(
                texts = paneTexts,
                items = deletedItems,
                busy = state.busy,
                onBack = { showDeleted = false },
                onRestore = { item ->
                    state.perform {
                        if (tabIndex == 0) ideaRepo.restoreDeletedTag(item.id) else ledgerRepo.restoreDeletedCategory(item.id)
                    }
                },
                onPurge = { item ->
                    state.perform {
                        if (tabIndex == 0) ideaRepo.purgeTag(item.id) else ledgerRepo.purgeCategory(item.id)
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else if (detailTag != null) {
            IdeaTagDetail(
                tag = detailTag,
                ideas = ideas.orEmpty(),
                listState = members,
                onOpenIdea = { recordId = it },
                busy = state.busy,
                onClose = { detailTagId = 0L },
                onRemoveIdea = { ideaId -> state.perform { ideaRepo.removeTagFromIdeas(detailTag.id, listOf(ideaId)) } },
                onAddIdeas = { ids -> state.perform { ideaRepo.addTagToIdeas(detailTag.id, ids) } },
                onEditTag = {
                    detailRename.request(LabelItem(detailTag.id, detailTag.name, ideaUsage[detailTag.id] ?: 0))
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else if (detailCategory != null) {
            CategoryDetail(
                category = detailCategory,
                entries = categoryEntries,
                listState = members,
                onOpenEntry = { recordId = it },
                busy = state.busy,
                onClose = { detailCategoryId = 0L },
                onEditCategory = {
                    detailRename.request(LabelItem(detailCategory.id, detailCategory.name, categoryUsage[detailCategory.id] ?: 0))
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            val selection = if (tabIndex == 0) ideaSelection else ledgerSelection
            val activeItems = if (tabIndex == 0) ideaItems else categoryItems
            if (selection.active) {
                selection.Header(remember(activeItems) { activeItems.mapTo(linkedSetOf()) { it.id } })
            } else {
                QingjiTopBar(
                    title = "标签管理",
                    navigation = { QingjiBackButton(onClose) },
                    actions = {
                        selection.Entry(
                            enabled = !state.busy && activeItems.isNotEmpty(),
                            textStyle = MaterialTheme.typography.labelLarge,
                        )
                        if (deletedItems.isNotEmpty()) DeletedItemsMenu(paneTexts, deletedItems.size) { showDeleted = true }
                    },
                )
            }
            (readError ?: state.error)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = QingjiSpacing.PageHorizontal, vertical = 8.dp))
            }
            if (!selection.active) LabelTabs(tabIndex) { next ->
                ideaSelection.close()
                ledgerSelection.close()
                state.clearError()
                tabIndex = next
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tabIndex == 0) {
                    LabelManagerPane(
                        items = ideaItems,
                        busy = state.busy,
                        texts = paneTexts,
                        selection = ideaSelection,
                        deletion = ideaDeletion,
                        onRename = { id, name -> state.perform { ideaRepo.renameTag(id, name) } },
                        onMerge = { source, target -> state.perform { ideaRepo.mergeTag(source, target) } },
                        onOpen = { item -> detailTagId = item.id },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    LabelManagerPane(
                        items = categoryItems,
                        busy = state.busy,
                        texts = paneTexts,
                        selection = ledgerSelection,
                        deletion = ledgerDeletion,
                        onRename = { id, name -> state.perform { ledgerRepo.renameCategory(id, name) } },
                        onMerge = { source, target -> state.perform { ledgerRepo.mergeCategory(source, target) } },
                        onOpen = { item -> detailCategoryId = item.id },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!selection.active) FloatingActionButton(
                    onClick = { if (!state.busy) { addText = ""; adding = true } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).size(52.dp)
                        .semantics { contentDescription = paneTexts.addEntry },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) { QingjiIcon(ActionIcon.Add) }
            }
        }
    }
    if (adding) {
        val texts = if (tabIndex == 0) IdeaLabelTexts else LedgerLabelTexts
        LabelNameDialog(
            title = texts.addDialogTitle,
            fieldLabel = texts.addLabel,
            value = addText,
            onValueChange = { addText = it },
            confirmLabel = texts.addConfirm,
            busy = state.busy,
            onDismiss = { adding = false },
            onSave = {
                val next = addText.trim()
                adding = false
                if (next.isEmpty()) return@LabelNameDialog
                if (tabIndex == 0) state.perform { ideaRepo.addTag(next) }
                else state.perform { ledgerRepo.addCategory(next) }
            },
        )
    }
    // 详情页改名：成功则标题胶囊随 tags / categories 流刷新；撞名合并后源项消失，详情页由上方 LaunchedEffect 退回列表。
    val detailIsCategory = detailCategory != null
    LabelRenameDialogs(
        flow = detailRename,
        items = if (detailIsCategory) categoryItems else ideaItems,
        busy = state.busy,
        texts = if (detailIsCategory) LedgerLabelTexts else IdeaLabelTexts,
        onRename = { id, name ->
            if (detailIsCategory) state.perform { ledgerRepo.renameCategory(id, name) }
            else state.perform { ideaRepo.renameTag(id, name) }
        },
        onMerge = { source, target ->
            if (detailIsCategory) state.perform { ledgerRepo.mergeCategory(source, target) }
            else state.perform { ideaRepo.mergeTag(source, target) }
        },
    )
}
