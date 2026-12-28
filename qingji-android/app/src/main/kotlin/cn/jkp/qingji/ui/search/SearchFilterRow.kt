package cn.jkp.qingji.ui.search

import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.search.LedgerFlow
import cn.jkp.qingji.domain.search.SearchFilters
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.TimeFilter
import cn.jkp.qingji.domain.search.TimePreset
import cn.jkp.qingji.domain.search.TodoStatus
import cn.jkp.qingji.ui.components.keyboardTap
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.smallMetadata

@Composable
internal fun SearchFilterRow(
    filters: SearchFilters,
    kind: SearchKind?,
    apply: (SearchFilters) -> Unit,
) {
    val focus = LocalFocusManager.current
    var options by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf(false) }
    val ledger = kind == SearchKind.LEDGER
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = QingjiSpacing.PageHorizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SearchTimeChip(filters.time, kind, { apply(filters.copy(time = it)) }, Modifier.keyboardTap(), compact = true)
        SearchChip(
            if (ledger) filters.flow?.label ?: "收支" else "更多筛选", filters.flow != null,
            { focus.clearFocus(); options = true },
            filters.flow?.let { { apply(filters.copy(flow = null)) } },
            Modifier.keyboardTap(), compact = true,
        )
        if (ledger) SearchChip(
            filters.amount?.label() ?: "金额", filters.amount != null,
            { focus.clearFocus(); amount = true }, { apply(filters.copy(amount = null)) },
            Modifier.keyboardTap(), compact = true,
        )
        if (!filters.isEmpty) TextButton(
            onClick = { apply(SearchFilters()) }, modifier = Modifier.heightIn(min = 48.dp).keyboardTap(),
        ) { Text("重置") }
    }
    if (options) FilterSheet(if (ledger) "收支" else "更多筛选", { options = false }) {
        if (!ledger) {
            FilterHeading("待办状态")
            TodoStatus.entries.forEach { status ->
                Option(status.filterLabel, false) {
                    options = false
                    apply(filters.copy(todoStatus = status))
                }
            }
            FilterHeading("账目")
        } else Option("全部收支", filters.flow == null) {
            options = false
            apply(filters.copy(flow = null))
        }
        LedgerFlow.entries.forEach { flow ->
            Option(flow.label, flow == filters.flow) {
                options = false
                apply(filters.copy(flow = flow))
            }
        }
        if (!ledger) Option("金额范围", false) {
            options = false
            amount = true
        }
    }
    if (amount) AmountFilterSheet(filters.amount, { amount = false }) { range ->
        amount = false
        apply(filters.copy(amount = range))
    }
}

@Composable
private fun FilterHeading(label: String) {
    Text(label, Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SearchTimeChip(
    time: TimeFilter?,
    timeKind: SearchKind?,
    onTime: (TimeFilter?) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    var showRange by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Box(modifier) {
        var open by remember { mutableStateOf(false) }
        SearchChip(
            compact = compact,
            label = time?.valueLabel() ?: "时间",
            selected = time != null,
            onClick = { focusManager.clearFocus(); keyboard?.hide(); open = true },
            onClear = time?.let { { onTime(null) } },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (timeKind == null) {
                // “全部”下说明三类各用哪个日期，避免用户误以为都按创建时间。
                Text(
                    "待办看截止、账目看发生、想法看记录",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.smallMetadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TimePreset.entries.filterNot { it == TimePreset.TOMORROW || it == TimePreset.NEXT_WEEK }.forEach { preset ->
                DropdownMenuItem(text = { Text(preset.label) }, onClick = {
                    open = false
                    if (preset == TimePreset.CUSTOM) showRange = true else onTime(TimeFilter(preset))
                })
            }
            if (time != null) {
                DropdownMenuItem(text = { Text("清除时间条件") }, onClick = { open = false; onTime(null) })
            }
        }
    }
    if (showRange) {
        DateRangeDialog(
            initial = time?.takeIf { it.preset == TimePreset.CUSTOM },
            onDismiss = { showRange = false },
            onConfirm = { start, end -> showRange = false; onTime(TimeFilter(TimePreset.CUSTOM, start, end)) },
        )
    }
}
