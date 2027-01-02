package cn.jkp.qingji.ui.ledger

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.ui.components.QingjiChip
import cn.jkp.qingji.ui.components.amountStyle
import cn.jkp.qingji.ui.components.measureAmountWidth
import cn.jkp.qingji.ui.components.qingjiChipColors
import cn.jkp.qingji.ui.theme.amountRow
import cn.jkp.qingji.ui.theme.metadata
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val RowMinAmount = 12.sp

/** 金额最多占行宽的比例，剩余宽度留给标题与副标题。 */
private const val InlineAmountFraction = 0.55f

/**
 * Compact ledger row: title, note or category, time and category chip below,
 * amount on the right. Editing lives on the row itself; deleting stays in the editor.
 */
@Composable
internal fun LedgerRow(
    entry: LedgerEntryEntity, categoryName: String, zone: ZoneId, selected: Boolean,
    contentModifier: Modifier = Modifier,
) {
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
        BoxWithConstraints(
            contentModifier.fillMaxWidth().defaultMinSize(minHeight = 62.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            val contentWidth = maxWidth
            val maxInline = contentWidth * InlineAmountFraction
            val amountText = amountLabel(entry.amountFen, income)
            val style = MaterialTheme.typography.amountRow
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val fitsInline = remember(amountText, maxInline, style, density.density, density.fontScale, measurer) {
                measureAmountWidth(amountText, amountStyle(style, RowMinAmount), measurer) <=
                    with(density) { maxInline.roundToPx() }
            }
            if (fitsInline) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RowContent(entry, title, note, time, categoryName, Modifier.weight(1f))
                    LedgerAmount(
                        entry.amountFen, income, Modifier.align(Alignment.CenterVertically),
                        maxWidth = maxInline, minFontSize = RowMinAmount,
                    )
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RowContent(entry, title, note, time, categoryName, Modifier.fillMaxWidth())
                    LedgerAmount(
                        entry.amountFen, income, Modifier.align(Alignment.End),
                        maxWidth = contentWidth, minFontSize = RowMinAmount,
                    )
                }
            }
        }
    }
}

@Composable
private fun RowContent(
    entry: LedgerEntryEntity,
    title: String,
    note: String,
    time: String,
    categoryName: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title.ifEmpty { note.ifEmpty { categoryName } },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        entry.fxSnapshot?.let { value ->
            Text(remember(value) { cn.jkp.qingji.domain.ledger.ForeignMoney.decode(value).originalText },
                style = MaterialTheme.typography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
}
