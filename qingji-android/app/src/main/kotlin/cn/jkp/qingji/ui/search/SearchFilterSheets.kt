package cn.jkp.qingji.ui.search

import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.components.KeyboardTap
import androidx.compose.ui.platform.LocalFocusManager
import cn.jkp.qingji.ui.components.dismissKeyboardOutside
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiIconButton
import cn.jkp.qingji.ui.components.QingjiChevron
import cn.jkp.qingji.ui.components.ChevronDirection
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import cn.jkp.qingji.ui.components.QingjiDateRangeDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.search.AmountRange
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.parseAmountBound
import java.time.LocalDate
import cn.jkp.qingji.ui.theme.SecondaryActionWeight
import cn.jkp.qingji.ui.theme.DialogTitleWeight

@Composable
internal fun SearchChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onClear: (() -> Unit)?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val removable = selected && onClear != null
    Surface(
        onClick = onClick,
        shape = if (compact) RoundedCornerShape(50) else RoundedCornerShape(8.dp),
        color = if (selected) colors.secondaryContainer else Color.Transparent,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        border = BorderStroke(1.dp, if (selected) Color.Transparent else colors.outlineVariant),
        modifier = modifier.heightIn(min = 48.dp).semantics {
            contentDescription = label + if (selected) "，已选中，可移除" else ""
        },
    ) {
        Row(
            modifier = Modifier.padding(start = if (compact) 14.dp else 8.dp, end = if (removable) 0.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 固定条件宽度，长名称省略，保留清除按钮的触控区域。
            Text(
                label, modifier = Modifier.weight(1f, fill = !compact),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (removable) {
                QingjiIconButton(ActionIcon.Close, "移除$label", onClick = onClear)
            } else {
                QingjiChevron(Modifier.size(18.dp), ChevronDirection.Down, tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun DateRangeDialog(
    initial: TimeFilter?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, LocalDate) -> Unit,
) = QingjiDateRangeDialog(initial?.customStart, initial?.customEnd, onDismiss, onConfirm)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AmountFilterSheet(
    initial: AmountRange?,
    onDismiss: () -> Unit,
    onApply: (AmountRange?) -> Unit,
) {
    var minText by rememberSaveable { mutableStateOf(initial?.minFen?.let { fenText(it) }.orEmpty()) }
    var maxText by rememberSaveable { mutableStateOf(initial?.maxFen?.let { fenText(it) }.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        val focus = LocalFocusManager.current
        Column(
            Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("金额范围", style = MaterialTheme.typography.titleMedium)
            Text(
                "按绝对值比较，收入与支出都算。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = minText,
                    onValueChange = { minText = it },
                    label = { Text("最小（元）") },
                    placeholder = { Text("不限") },
                    modifier = Modifier.weight(1f).dismissKeyboardOutside(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(
                    value = maxText,
                    onValueChange = { maxText = it },
                    label = { Text("最大（元）") },
                    placeholder = { Text("不限") },
                    modifier = Modifier.weight(1f).dismissKeyboardOutside(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onApply(null) }, modifier = Modifier.keyboardTap()) { Text("清除金额条件", fontWeight = SecondaryActionWeight) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消", fontWeight = SecondaryActionWeight) }
                Button(modifier = Modifier.keyboardTap(KeyboardTap.KeepAndExecute), onClick = {
                    try {
                        val min = parseAmountBound(minText)
                        val max = parseAmountBound(maxText)
                        require(min == null || max == null || min <= max) { "最小金额不能大于最大金额" }
                        focus.clearFocus()
                        onApply(if (min == null && max == null) null else AmountRange(min, max))
                    } catch (e: IllegalArgumentException) {
                        error = e.message ?: "金额格式无效"
                    }
                }) { Text("应用") }
            }
        }
    }
}

private fun fenText(fen: Long): String =
    java.math.BigDecimal.valueOf(fen, 2).stripTrailingZeros().toPlainString()

/** 类型被当前筛选条件限制时的确认弹窗：移除条件，改为查看该类型。 */
@Composable
internal fun BlockedKindDialog(
    kind: SearchKind,
    source: SearchKind,
    onDismiss: () -> Unit,
    onRemoveCondition: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("该条件只对${source.label}有效", fontWeight = DialogTitleWeight) },
        text = { Text("移除不兼容的条件，保留关键词和时间，改为搜索${kind.label}？") },
        confirmButton = {
            TextButton(onClick = onRemoveCondition) { Text("移除条件", fontWeight = SecondaryActionWeight) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", fontWeight = SecondaryActionWeight) } },
    )
}
