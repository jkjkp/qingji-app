package cn.jkp.qingji.ui.ledger

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.R
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiSelectableChip
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.theme.QingjiSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val LedgerCategoryEntity.label get() = if (isDeleted) "$name（已删除）" else name

@Composable
internal fun EntryDetails(
    category: LedgerCategoryEntity?,
    income: Boolean,
    refund: Boolean,
    date: String,
    time: String,
    title: TextFieldState,
    note: TextFieldState,
    enabled: Boolean,
    viewport: Int,
    onCategory: () -> Unit,
    onDate: () -> Unit,
    onRefund: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val inset = QingjiSpacing.CardPadding
    val line = Modifier.padding(horizontal = inset)
    Surface(
        shape = RoundedCornerShape(16.dp), color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column {
            DetailRow(R.drawable.ic_idea_tag, "类别", enabled, onCategory) {
                if (category != null) QingjiChip(category.label, qingjiChipColors(category.name))
                else Text("选择类别", style = typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (income) {
                HorizontalDivider(line, color = colors.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 58.dp)
                        .toggleable(refund, enabled, Role.Checkbox, onValueChange = onRefund).padding(horizontal = inset, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("这是退款", style = typography.bodyMedium)
                        Text("沿用原消费类别", style = typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                    Checkbox(refund, null, enabled = enabled)
                }
            }
            HorizontalDivider(line, color = colors.outlineVariant)
            DetailRow(R.drawable.ic_calendar, "发生时间", enabled, onDate) {
                val day = LocalDate.parse(date).format(DateTimeFormatter.ofPattern("yyyy年M月d日"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(day, style = typography.bodyMedium)
                    Text(time, style = typography.bodyMedium)
                }
            }
            HorizontalDivider(line, color = colors.outlineVariant)
            EntryTextField(title, "标题", R.drawable.ic_edit, enabled, viewport, singleLine = true)
            HorizontalDivider(line, color = colors.outlineVariant)
            EntryTextField(note, "备注", R.drawable.ic_entry_note, enabled, viewport, singleLine = false)
        }
    }
}

@Composable
private fun EntryTextField(
    state: TextFieldState, label: String, icon: Int, enabled: Boolean, viewport: Int, singleLine: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val inset = QingjiSpacing.CardPadding
    // 横屏时按键盘上方剩余高度控制可见行数，超长备注在输入框内滚动。
    val padding = if (viewport < with(LocalDensity.current) { 96.dp.roundToPx() }) 6.dp else 12.dp
    val lines = with(LocalDensity.current) {
        if (viewport == 0) 5 else ((viewport - 2 * padding.roundToPx()) /
            typography.bodyLarge.lineHeight.roundToPx()).coerceIn(1, 5)
    }
    BasicTextField(
        state = state, enabled = enabled,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }.ledgerField(viewport),
        textStyle = typography.bodyLarge.copy(color = colors.onSurface, textAlign = TextAlign.End),
        cursorBrush = SolidColor(colors.primary),
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(maxHeightInLines = lines),
        decorator = { field ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = inset, vertical = padding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(painterResource(icon), null, Modifier.size(20.dp), colors.onSurfaceVariant)
                Text(label, style = typography.bodyMedium)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (state.text.isEmpty()) Text("添加$label", style = typography.bodyLarge, color = colors.onSurfaceVariant)
                    field()
                }
            }
        },
    )
}

@Composable
private fun DetailRow(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = QingjiSpacing.CardPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        // 空间不足时，日期和时间整体移到标签下方，不在年月日中间断行。
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium)
            content()
        }
        QingjiChevron(Modifier.size(18.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntryCategorySheet(
    categories: List<LedgerCategoryEntity>,
    selected: Long,
    onDismiss: () -> Unit,
    onSelect: (Long) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("选择类别", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onDismiss) { Text("取消") }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(100.dp),
                modifier = Modifier.heightIn(max = 360.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(categories, key = { it.id }) { category ->
                    QingjiSelectableChip(category.label, category.id == selected, qingjiChipColors(category.name),
                        onClick = { onSelect(category.id) })
                }
            }
        }
    }
}
