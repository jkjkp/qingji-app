package cn.jkp.qingji.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 底部单选面板的一个条目；类型与重复共用，选择后立即生效并收起面板。 */
internal data class OptionItem(
    val label: String,
    val selected: Boolean,
    val color: Int? = null,
    val description: String? = null,
    val icon: ActionIcon? = null,
    val actionIcon: ActionIcon? = null,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val onClick: () -> Unit,
)

/** 与设置提醒、搜索筛选一致的底部单选列表，避免属性行弹出贴边小浮层。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OptionSheet(
    title: String,
    groups: List<List<OptionItem>>,
    showLeading: Boolean = false,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.fillMaxWidth().testTag("optionSheet").padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(title, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup()) {
                groups.forEachIndexed { index, group ->
                    if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                    group.forEach { item -> OptionRow(item, showLeading) }
                }
            }
        }
    }
}

@Composable
private fun OptionRow(item: OptionItem, showLeading: Boolean) {
    val colors = MaterialTheme.colorScheme
    val tint = if (item.selected) colors.primary else colors.onSurface
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(item.selected, role = Role.RadioButton, onClick = item.onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showLeading) {
            // 固定图标列宽，让「无类型」与带色点的类型文字左缘对齐。
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                when {
                    item.color != null -> Box(
                        Modifier.size(12.dp).background(Color(item.color or 0xFF000000.toInt()), CircleShape)
                    )
                    item.icon != null -> QingjiIcon(item.icon, size = 20.dp, tint = colors.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                item.label, style = MaterialTheme.typography.bodyLarge, color = tint,
                fontWeight = if (item.selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            item.description?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        val action = item.onAction
        val actionIcon = item.actionIcon
        if (action != null && actionIcon != null) {
            IconButton(onClick = action, modifier = Modifier.size(48.dp)) {
                QingjiIcon(actionIcon, item.actionLabel, size = 18.dp, tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(4.dp))
        }
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (item.selected) QingjiIcon(ActionIcon.Check, size = 20.dp, tint = colors.primary)
        }
    }
}
