package cn.jkp.qingji.ui.ideas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.idea.IdeaTagEntity
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.SecondaryActionWeight

/** 想法列表多选后的批量加标签面板：只更新标签关联，不打开编辑页。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IdeaBatchTagSheet(
    tags: List<IdeaTagEntity>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<Long>) -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    val chosenSet = chosen.toSet()
    val activeTags = remember(tags) { tags.filter { !it.isDeleted } }
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal)) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text("取消", fontWeight = SecondaryActionWeight, color = colors.onSurfaceVariant) }
                Text("加标签", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { onConfirm(chosenSet) }, enabled = !busy && chosenSet.isNotEmpty()) {
                    Text(if (chosenSet.isEmpty()) "添加" else "添加 ${chosenSet.size}")
                }
            }
            Text(
                "已加过的标签不会重复添加",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            if (activeTags.isEmpty()) {
                Text(
                    "还没有可用标签，请先到「我的 → 标签」创建。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
                Spacer(Modifier.heightIn(min = 48.dp))
            } else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(activeTags, key = { it.id }) { tag ->
                    val checked = tag.id in chosenSet
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(
                            value = checked, role = Role.Checkbox,
                            onValueChange = { chosen = if (checked) chosen - tag.id else chosen + tag.id },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(tag.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.size(16.dp).background(qingjiChipColors(tag.name).container, CircleShape))
                    }
                }
            }
            Button(
                onClick = { onConfirm(chosenSet) },
                enabled = !busy && chosenSet.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 48.dp),
                shape = RoundedCornerShape(50),
            ) { Text(if (chosenSet.isEmpty()) "选择要添加的标签" else "添加 ${chosenSet.size} 个标签") }
        }
    }
}
