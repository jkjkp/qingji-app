package cn.jkp.qingji.ui.labels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.LedgerCategoryEntity
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.ui.components.ActionIcon
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.QingjiIcon
import cn.jkp.qingji.ui.components.QingjiSectionHead
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.ledger.LedgerRow
import cn.jkp.qingji.ui.ledger.ledgerDays
import cn.jkp.qingji.ui.ledger.weekdayLabel
import cn.jkp.qingji.ui.theme.QingjiSpacing
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 类别详情：按天分组，点账目打开详情；点顶部类别可改名（撞名合并后退回管理列表）。 */
@Composable
internal fun CategoryDetail(
    category: LedgerCategoryEntity,
    entries: List<LedgerEntryEntity>,
    busy: Boolean,
    listState: LazyListState,
    onOpenEntry: (Long) -> Unit,
    onClose: () -> Unit,
    onEditCategory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zone = remember { ZoneId.systemDefault() }
    val currentYear = remember(zone) { Instant.ofEpochMilli(SystemTimeProvider.nowMillis()).atZone(zone).year }
    val days = remember(entries, zone) { ledgerDays(entries, zone) }
    BackHandler(enabled = true) { onClose() }

    Column(modifier) {
        QingjiTopBar(title = "类别详情", navigation = { QingjiBackButton(onClose) })
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(
                start = QingjiSpacing.PageHorizontal, top = QingjiSpacing.GapMd,
                end = QingjiSpacing.PageHorizontal, bottom = QingjiSpacing.ListBottom,
            ),
            verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapSm),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 顶部类别即改名入口：点击弹名称对话框，右侧小铅笔提示可编辑。
                    Row(
                        Modifier.heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(QingjiDesign.shapes.chipRadius))
                            .clickable(enabled = !busy, onClickLabel = "修改类别", onClick = onEditCategory)
                            .testTag("categoryDetailEdit"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        QingjiChip(category.name, qingjiChipColors(category.name))
                        QingjiIcon(
                            ActionIcon.Edit, null, size = 14.dp,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${entries.size} 笔账目",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (entries.isEmpty()) item {
                Text(
                    "还没有账目",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            days.forEach { (day, dayEntries) ->
                item(key = "day-$day") { QingjiSectionHead(dayLabel(day, currentYear)) }
                items(dayEntries, key = { it.id }) { entry ->
                    LedgerRow(
                        entry, category.name, zone, selected = false,
                        contentModifier = Modifier.clickable(enabled = !busy, onClickLabel = "查看账目详情") {
                            onOpenEntry(entry.id)
                        },
                    )
                }
            }
        }
    }
}

private fun dayLabel(day: LocalDate, currentYear: Int): String {
    val date = if (day.year == currentYear) "${day.monthValue} 月 ${day.dayOfMonth} 日"
    else "${day.year} 年 ${day.monthValue} 月 ${day.dayOfMonth} 日"
    return "$date · ${weekdayLabel(day.dayOfWeek)}"
}
