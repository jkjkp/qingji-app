package cn.jkp.qingji.ui.components.labels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiSectionHead
import cn.jkp.qingji.ui.components.QingjiSurface
import cn.jkp.qingji.ui.components.deletion.DeleteBar
import cn.jkp.qingji.ui.components.deletion.DeleteController
import cn.jkp.qingji.ui.components.deletion.Item
import cn.jkp.qingji.ui.components.deletion.Selection
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.theme.QingjiSpacing

/**
 * 想法标签与记账类别共用的管理面板：双列紧凑卡片，卡片本身不响应点按，动作都在「⋯」菜单
 * （修改 / 删除，想法标签另有「查看想法」详情入口）；不显示引用数（数量只在合并/清除确认、
 * 详情菜单与标签详情出现）；新建入口在页面层由右下角悬浮按钮承担（见 LabelScreen）。
 * 已删除区折叠在底部，可恢复与彻底清除；差异只在文案与回调，由调用方注入。
 */
@Composable
internal fun LabelManagerPane(
    items: List<LabelItem>,
    deletedItems: List<LabelItem>,
    busy: Boolean,
    texts: LabelPaneTexts,
    selection: Selection,
    deletion: DeleteController,
    onRename: (id: Long, name: String) -> Unit,
    onMerge: (sourceId: Long, targetId: Long) -> Unit,
    onRestore: (LabelItem) -> Unit,
    onPurge: (LabelItem) -> Unit,
    onOpen: ((LabelItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var renaming by remember { mutableStateOf<LabelItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var merging by remember { mutableStateOf<Pair<LabelItem, LabelItem>?>(null) }
    var purging by remember { mutableStateOf<LabelItem?>(null) }
    var showDeleted by rememberSaveable { mutableStateOf(false) }
    val rows = remember(items) { items.chunked(2) }

    Column(modifier.fillMaxWidth()) {
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(
                start = QingjiSpacing.PageHorizontal, top = QingjiSpacing.CardPadding,
                end = QingjiSpacing.PageHorizontal, bottom = 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
        ) {
            item {
                QingjiSectionHead(texts.currentTitle, trailing = "${items.size} 个")
            }
            items(rows, key = { row -> row.first().id }) { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
                ) {
                    row.forEach { item ->
                        LabelCell(
                            item = item,
                            busy = busy,
                            texts = texts,
                            selection = selection,
                            onOpen = onOpen,
                            onRename = { renaming = item; renameText = item.name },
                            onDelete = { deletion.request(item.id) {} },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (!selection.active && deletedItems.isNotEmpty()) item {
                Column(Modifier.padding(top = 10.dp)) {
                    Text(
                        texts.hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { showDeleted = !showDeleted },
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Text(
                            "${texts.deletedSection}（${deletedItems.size}）",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (showDeleted) "收起" else "展开")
                    }
                }
            }
            if (!selection.active && showDeleted) items(deletedItems, key = { "deleted-${it.id}" }) { item ->
                QingjiSurface(Modifier.fillMaxWidth().testTag("deletedRow-${item.id}")) {
                    Row(
                        Modifier.fillMaxWidth().defaultMinSize(56.dp).padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            QingjiChip(item.name, qingjiChipColors(item.name))
                        }
                        TextButton(
                            onClick = { onRestore(item) },
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) { Text("恢复") }
                        TextButton(
                            onClick = { purging = item },
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 44.dp),
                            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) { Text("彻底清除") }
                    }
                }
            }
        }
        selection.DeleteBar(deletion)
    }

    renaming?.let { target ->
        val next = renameText.trim()
        LabelNameDialog(
            title = texts.editDialogTitle,
            fieldLabel = texts.addLabel,
            value = renameText,
            onValueChange = { renameText = it },
            confirmLabel = "保存名称",
            busy = busy,
            onDismiss = { renaming = null },
            onSave = {
                renaming = null
                if (next.isEmpty() || next == target.name) return@LabelNameDialog
                val conflict = items.firstOrNull { it.id != target.id && it.name == next }
                if (conflict != null) merging = target to conflict else onRename(target.id, next)
            },
        )
    }
    merging?.let { (source, target) ->
        LabelMergeDialog(
            title = texts.mergeTitle,
            message = texts.mergeImpact(source.name, target.name, source.usage),
            busy = busy,
            onDismiss = { merging = null },
            onConfirm = { merging = null; onMerge(source.id, target.id) },
        )
    }
    purging?.let { target ->
        LabelPurgeDialog(
            title = texts.purgeTitle,
            message = texts.purgeImpact(target.name, target.usage),
            busy = busy,
            onDismiss = { purging = null },
            onConfirm = { purging = null; onPurge(target) },
        )
    }
}

/** 双列网格中的单个标签格子：左侧粉彩胶囊、右侧「⋯」；多选态由 Selection.Item 补勾选框。 */
@Composable
private fun LabelCell(
    item: LabelItem,
    busy: Boolean,
    texts: LabelPaneTexts,
    selection: Selection,
    onOpen: ((LabelItem) -> Unit)?,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    QingjiSurface(modifier.fillMaxWidth().testTag("${texts.rowTagPrefix}-${item.id}")) {
        selection.Item(item.id, enabled = !busy) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    QingjiChip(item.name, qingjiChipColors(item.name))
                }
                if (!selection.active) {
                    LabelRowMenu(
                        item = item,
                        busy = busy,
                        texts = texts,
                        onDetail = onOpen?.let { open -> { open(item) } },
                        onRename = onRename,
                        onDelete = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun LabelRowMenu(
    item: LabelItem,
    busy: Boolean,
    texts: LabelPaneTexts,
    onDetail: (() -> Unit)?,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember(item.id) { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { open = true },
            enabled = !busy,
            modifier = Modifier.size(48.dp),
        ) {
            QingjiIcon(ActionIcon.More, "${texts.moreAction}：${item.name}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val detailAction = texts.detailAction
            if (detailAction != null && onDetail != null) {
                DropdownMenuItem(
                    text = { Text("$detailAction（${item.usage} 条）") },
                    onClick = { open = false; onDetail() },
                )
            }
            DropdownMenuItem(
                text = { Text(texts.editAction) },
                onClick = { open = false; onRename() },
            )
            DropdownMenuItem(
                text = { Text(texts.deleteAction, color = MaterialTheme.colorScheme.error) },
                onClick = { open = false; onDelete() },
            )
        }
    }
}
