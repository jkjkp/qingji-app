package cn.jkp.qingji.ui.labels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.components.QingjiSurface
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.labels.LabelItem
import cn.jkp.qingji.ui.components.labels.LabelPaneTexts
import cn.jkp.qingji.ui.components.labels.LabelPurgeDialog
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.theme.QingjiSpacing

/**
 * 已删除标签 / 类别的独立页面：入口收进标签管理页顶栏的「更多选项」菜单，
 * 管理主页不再展示删除说明与折叠区；说明文字只在本页出现一次。
 */
@Composable
internal fun DeletedLabelsPage(
    texts: LabelPaneTexts,
    items: List<LabelItem>,
    busy: Boolean,
    onBack: () -> Unit,
    onRestore: (LabelItem) -> Unit,
    onPurge: (LabelItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var purging by remember { mutableStateOf<LabelItem?>(null) }
    BackHandler(enabled = true) { onBack() }

    Column(modifier) {
        QingjiTopBar(title = texts.deletedSection, navigation = { QingjiBackButton(onBack) })
        if (items.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    texts.deletedEmpty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Text(
                texts.hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    start = QingjiSpacing.PageHorizontal,
                    top = QingjiSpacing.GapSm,
                    end = QingjiSpacing.PageHorizontal,
                ),
            )
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = QingjiSpacing.PageHorizontal, top = QingjiSpacing.GapSm,
                    end = QingjiSpacing.PageHorizontal, bottom = QingjiSpacing.ListBottom,
                ),
                verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
            ) {
                items(items, key = { it.id }) { item ->
                    DeletedLabelRow(item, busy, onRestore = { onRestore(item) }, onPurge = { purging = item })
                }
            }
        }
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

/** 单列全宽的已删除行：粉彩胶囊、恢复与错误色的彻底清除。 */
@Composable
private fun DeletedLabelRow(
    item: LabelItem,
    busy: Boolean,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    QingjiSurface(Modifier.fillMaxWidth().testTag("deletedRow-${item.id}")) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                QingjiChip(item.name, qingjiChipColors(item.name))
            }
            TextButton(
                onClick = onRestore,
                enabled = !busy,
                modifier = Modifier.heightIn(min = 44.dp),
            ) { Text("恢复") }
            TextButton(
                onClick = onPurge,
                enabled = !busy,
                modifier = Modifier.heightIn(min = 44.dp),
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) { Text("彻底清除") }
        }
    }
}

/** 标签管理页顶栏溢出菜单：仅在当前分区存在已删除项时显示，唯一入口指向已删除页。 */
@Composable
internal fun DeletedItemsMenu(texts: LabelPaneTexts, count: Int, onOpen: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        QingjiIconButton(ActionIcon.More, "更多选项") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("${texts.deletedSection}（$count）") },
                onClick = { open = false; onOpen() },
            )
        }
    }
}
