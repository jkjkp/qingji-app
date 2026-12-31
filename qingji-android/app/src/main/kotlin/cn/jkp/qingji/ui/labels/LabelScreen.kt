package cn.jkp.qingji.ui.labels

import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import cn.jkp.qingji.ui.theme.QingjiSpacing
import kotlinx.coroutines.flow.catch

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
    onClose: () -> Unit = {},
) {
    val container = rememberAppContainer()
    val ideaRepo = suppliedIdeaRepository ?: requireNotNull(container) { "缺少依赖容器" }.ideas
    val ledgerRepo = suppliedLedgerRepository ?: requireNotNull(container) { "缺少依赖容器" }.ledger
    val scope = rememberCoroutineScope()
    val state = remember(scope) { LabelActionState(scope) }
    var tabIndex by rememberSaveable(initialTab) { mutableIntStateOf(if (initialTab == LabelTab.Category) 1 else 0) }
    var detailTagId by rememberSaveable { mutableLongStateOf(0L) }
    var readError by remember { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var addText by remember { mutableStateOf("") }

    val ideaSelection = remember { Selection() }
    val ledgerSelection = remember { Selection() }
    val ideaDeletion = rememberDeletion(ideaRepo.labelDeletions)
    val ledgerDeletion = rememberDeletion(ledgerRepo.labelDeletions)

    val tags by remember(ideaRepo) {
        ideaRepo.observeTags().catch { readError = "标签读取失败，请返回重试" }
    }.collectAsState(initial = emptyList())
    val ideaUsage by remember(ideaRepo) {
        ideaRepo.observeTagUsage().catch { readError = "标签读取失败，请返回重试" }
    }.collectAsState(initial = emptyMap())
    val ideas by remember(ideaRepo) {
        ideaRepo.observeIdeas("").catch { readError = "想法读取失败，请返回重试" }
    }.collectAsState(initial = null)
    val categories by remember(ledgerRepo) {
        ledgerRepo.observeCategories().catch { readError = "类别读取失败，请返回重试" }
    }.collectAsState(initial = emptyList())
    val categoryUsage by remember(ledgerRepo) {
        ledgerRepo.observeCategoryUsage().catch { readError = "类别读取失败，请返回重试" }
    }.collectAsState(initial = emptyMap())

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
    LaunchedEffect(detailTagId, tags) { if (detailTagId != 0L && detailTag == null) detailTagId = 0L }

    Column(modifier.fillMaxWidth()) {
        if (detailTag != null) {
            IdeaTagDetail(
                tag = detailTag,
                ideas = ideas.orEmpty(),
                busy = state.busy,
                onClose = { detailTagId = 0L },
                onRemoveIdea = { ideaId -> state.perform { ideaRepo.removeTagFromIdeas(detailTag.id, listOf(ideaId)) } },
                onAddIdeas = { ids -> state.perform { ideaRepo.addTagToIdeas(detailTag.id, ids) } },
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
            val paneTexts = if (tabIndex == 0) IdeaLabelTexts else LedgerLabelTexts
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tabIndex == 0) {
                    LabelManagerPane(
                        items = ideaItems,
                        deletedItems = deletedTags,
                        busy = state.busy,
                        texts = paneTexts,
                        selection = ideaSelection,
                        deletion = ideaDeletion,
                        onRename = { id, name -> state.perform { ideaRepo.renameTag(id, name) } },
                        onMerge = { source, target -> state.perform { ideaRepo.mergeTag(source, target) } },
                        onRestore = { item -> state.perform { ideaRepo.restoreDeletedTag(item.id) } },
                        onPurge = { item -> state.perform { ideaRepo.purgeTag(item.id) } },
                        onOpen = { item -> detailTagId = item.id },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    LabelManagerPane(
                        items = categoryItems,
                        deletedItems = deletedCategories,
                        busy = state.busy,
                        texts = paneTexts,
                        selection = ledgerSelection,
                        deletion = ledgerDeletion,
                        onRename = { id, name -> state.perform { ledgerRepo.renameCategory(id, name) } },
                        onMerge = { source, target -> state.perform { ledgerRepo.mergeCategory(source, target) } },
                        onRestore = { item -> state.perform { ledgerRepo.restoreDeletedCategory(item.id) } },
                        onPurge = { item -> state.perform { ledgerRepo.purgeCategory(item.id) } },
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
}

/** 下划线文字页签：复用待办状态标签的语言，选中项近黑字 500 + 2.5dp 下划线，不用实心胶囊。 */
@Composable
private fun LabelTabs(selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            LabelTabItem("想法标签", selected == 0, Modifier.testTag("labelTab-idea")) { onSelect(0) }
            LabelTabItem("记账类别", selected == 1, Modifier.testTag("labelTab-category")) { onSelect(1) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** 触控区保持 48dp；水波纹只画在文字与下划线外的小圆角范围，避免整块灰色矩形。 */
@Composable
private fun LabelTabItem(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .indication(interaction, ripple(color = MaterialTheme.colorScheme.primary))
                .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.width(20.dp).height(2.5.dp).background(
                    if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                    RoundedCornerShape(2.dp),
                ),
            )
        }
    }
}
