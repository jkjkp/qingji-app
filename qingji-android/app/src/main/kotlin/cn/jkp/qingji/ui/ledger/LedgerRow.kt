package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.qingjiChipColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import cn.jkp.qingji.ui.theme.metadata

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

/**
 * Compact ledger row: title, note or category, time and category chip below,
 * amount on the right. Editing lives on the row itself; deleting stays in the editor.
 */
@Composable
internal fun LedgerRow(entry: LedgerEntryEntity, categoryName: String, zone: ZoneId, selected: Boolean) {
    val income = entry.entryType != "expense"
    val title = entry.title.orEmpty()
    val note = entry.note?.trim().orEmpty()
    val time = Instant.ofEpochMilli(entry.occurredTime).atZone(zone).format(timeFormat)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) androidx.compose.ui.graphics.Color.Transparent else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.defaultMinSize(minHeight = 62.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title.ifEmpty { note.ifEmpty { categoryName } },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = time, style = MaterialTheme.typography.metadata,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (title.isNotEmpty() || note.isNotEmpty()) QingjiChip(categoryName, qingjiChipColors(categoryName))
                    if (entry.isRefund) QingjiChip("退款", refundChipColors())
                    if (title.isNotEmpty() && note.isNotEmpty()) {
                        Text(note, style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            LedgerAmount(entry.amountFen, income, Modifier.align(Alignment.CenterVertically))
        }
    }
}
