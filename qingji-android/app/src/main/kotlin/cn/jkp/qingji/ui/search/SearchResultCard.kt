package cn.jkp.qingji.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.idea.ideaTimeLabel
import cn.jkp.qingji.domain.ledger.displayMoney
import cn.jkp.qingji.domain.search.SearchItem
import cn.jkp.qingji.domain.search.SearchKind
import cn.jkp.qingji.domain.search.SearchText
import cn.jkp.qingji.domain.search.taskMeta
import cn.jkp.qingji.domain.search.taskPreview
import cn.jkp.qingji.requireAppContainer
import cn.jkp.qingji.ui.components.QingjiAmount
import cn.jkp.qingji.ui.theme.amountRow
import cn.jkp.qingji.ui.theme.expenseColor
import cn.jkp.qingji.ui.theme.incomeColor
import cn.jkp.qingji.ui.theme.metadata
import java.time.Instant
import java.time.ZoneId

/** 类型放在次级信息中。账目依次展示标题、备注或类别，金额保持独立。 */
@Composable
internal fun SearchResultRow(
    item: SearchItem,
    showKind: Boolean,
    now: Long = requireAppContainer().timeProvider.nowMillis(),
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val zone = ZoneId.systemDefault()
    val title = SearchText(item.title, item.titleHighlights)
    val ledger = item.kind == SearchKind.LEDGER
    val primary = when {
        ledger && title.text.isBlank() -> item.snippet ?: SearchText(item.categoryName, item.categoryHighlights)
        item.kind == SearchKind.IDEA && title.text.isBlank() -> item.snippet ?: title
        else -> title
    }
    val preview = primary.taskPreview()
    val meta = buildAnnotatedString {
        fun part(label: String) {
            if (length > 0) append(" · ")
            append(label)
        }
        if (showKind) part(item.kind.label)
        if (item.kind == SearchKind.TODO) {
            val task = item.taskMeta(Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime())
            part(task.deadline)
            part(task.status.label)
        } else {
            item.occurredAt?.let { part(ideaTimeLabel(it, now, zone)) }
            if (ledger && (title.text.isNotBlank() || item.snippet != null)) {
                if (length > 0) append(" · ")
                append(highlighted(item.categoryName, item.categoryHighlights, colors.tertiary))
            }
            if (item.refund) part("退款")
            item.ideaTags.filter { it.matched }.take(3).forEach { tag ->
                val start = length
                part("#" + tag.name + if (tag.hidden) "（已隐藏）" else "")
                addStyle(SpanStyle(color = colors.tertiary), start, length)
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(highlighted(preview.text, preview.highlights, colors.tertiary), Modifier.weight(1f),
                style = type.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (item.completed) colors.onSurfaceVariant else colors.onSurface,
                textDecoration = if (item.completed) TextDecoration.LineThrough else null)
            if (ledger) QingjiAmount(
                (if (item.income) "+" else "−") + "¥" + displayMoney(item.amountFen),
                type.amountRow, if (item.income) incomeColor() else expenseColor(),
            )
        }
        if (item.kind == SearchKind.TODO || ((ledger || item.kind == SearchKind.IDEA) && title.text.isNotBlank())) item.snippet?.taskPreview()?.let {
            Text(highlighted(it.text, it.highlights, colors.tertiary), color = colors.onSurfaceVariant,
                style = type.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(meta, color = colors.onSurfaceVariant, style = type.metadata, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

internal fun highlighted(text: String, ranges: List<IntRange>, color: Color): AnnotatedString =
    buildAnnotatedString {
        append(text)
        ranges.forEach { range ->
            if (range.first in text.indices && range.last < text.length) {
                addStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold), range.first, range.last + 1)
            }
        }
    }
