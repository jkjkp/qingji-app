package cn.jkp.qingji.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.metadata
import cn.jkp.qingji.ui.theme.smallMetadata

internal data class PreviewTag(val name: String, val suffix: String, val matched: Boolean = false)

private const val PreviewLines = 2
private const val PreviewTags = 3

@Composable
internal fun IdeaPreview(
    time: String,
    tags: List<PreviewTag>,
    content: AnnotatedString,
    selected: Boolean = false,
    title: AnnotatedString? = null,
) {
    val typography = MaterialTheme.typography
    val fontScale = LocalDensity.current.fontScale
    // 默认 20dp 信息行和两行 24dp 正文；有标题时标题与正文各占一行，卡片仍保持 96dp 等高。
    val contentHeight = (20.dp + 24.dp * PreviewLines) * fontScale + QingjiSpacing.GapXs
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (selected) androidx.compose.ui.graphics.Color.Transparent else MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .height(contentHeight + QingjiSpacing.CompactRowVertical * 2)
                .padding(horizontal = QingjiSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(QingjiSpacing.GapXs, Alignment.CenterVertically),
        ) {
            IdeaMetadata(tags, time)
            if (title != null) Text(
                text = title,
                style = typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = content,
                style = typography.bodyLarge,
                maxLines = if (title != null) 1 else PreviewLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun IdeaMetadata(tags: List<PreviewTag>, time: String) {
    val typography = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val gap = 6.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = tags.size
        // 优先留出时间和折叠计数，每个胶囊至少能容纳两个汉字或一个字和省略号。
        val visible = if (count == 0) 0 else with(LocalDensity.current) {
            val available = constraints.maxWidth - measurer.measure(time, typography.metadata).size.width
            val chip = (16.dp + typography.smallMetadata.fontSize.toDp() * 2 + gap).roundToPx()
            (minOf(count, PreviewTags) downTo 1).firstOrNull { n ->
                val more = if (n == count) 0 else gap.roundToPx() +
                    measurer.measure("+${count - n}", typography.smallMetadata).size.width
                n * chip + more <= available
            } ?: 0
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = time,
                modifier = if (visible == 0) Modifier.weight(1f) else Modifier,
                style = typography.metadata,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (visible > 0) Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tags.take(visible).forEach { tag ->
                    QingjiChip(
                        tag.name + tag.suffix,
                        qingjiChipColors(tag.name),
                        modifier = Modifier.weight(1f, fill = false).then(
                            if (tag.matched) Modifier.border(1.dp, qingjiChipColors(tag.name).content, RoundedCornerShape(50))
                            else Modifier,
                        ),
                    )
                }
            }
            if (visible < count) Text("+${count - visible}", style = typography.smallMetadata, color = muted, maxLines = 1)
        }
    }
}
