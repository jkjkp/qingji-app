package cn.jkp.qingji.ui.components.labels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
 * 想法标签与记账类别共用的管理面板：双列紧凑卡片，动作都在「⋯」菜单（修改 / 删除）；
 * 想法标签整张卡片可点直接进入「查看想法」详情，记账类别卡片不可点；
 * 不显示引用数（数量只在合并/清除确认与标签详情出现）；新建入口在页面层由右下角悬浮按钮承担
 * （见 LabelScreen）。已删除项不在此展示，入口与页面由 LabelScreen 的顶栏菜单与 DeletedLabelsPage 承担。
 */
@Composable
internal fun LabelManagerPane(
    items: List<LabelItem>,
    busy: Boolean,
    texts: LabelPaneTexts,
    selection: Selection,
    deletion: DeleteController,
    onRename: (id: Long, name: String) -> Unit,
    onMerge: (sourceId: Long, targetId: Long) -> Unit,
    onOpen: ((LabelItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val rename = rememberLabelRenameFlow()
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
                            onRename = { rename.request(item) },
                            onDelete = { deletion.request(item.id) {} },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        selection.DeleteBar(deletion)
    }

    LabelRenameDialogs(
        flow = rename,
        items = items,
        busy = busy,
        texts = texts,
        onRename = onRename,
        onMerge = onMerge,
    )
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
        selection.Item(
            item.id,
            enabled = !busy,
            // 想法标签整张卡片（含胶囊与空白处）都是详情入口，水波纹铺满卡片；记账类别 open 为空保持不可点。
            open = onOpen?.let { open -> { open(item) } },
            openLabel = texts.openAction,
        ) {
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
