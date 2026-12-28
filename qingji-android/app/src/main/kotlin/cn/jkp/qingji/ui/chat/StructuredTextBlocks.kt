package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.jkp.qingji.agent.structured.MessagePart
import cn.jkp.qingji.agent.structured.ModelBlock

/** 追问只产生新的用户输入，不能充当确认或授权；没有回调时只读展示。 */
@Composable
internal fun ActionsBlock(block: ModelBlock.Actions, onPrompt: ((String) -> Unit)?) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        block.prompts.forEach { prompt ->
            AssistChip(
                onClick = { onPrompt?.invoke(prompt) },
                enabled = onPrompt != null,
                label = { Text(prompt) },
            )
        }
    }
}

@Composable
internal fun BodyText(block: ModelBlock.Text, valueText: (String) -> String?) {
    Text(
        buildAnnotatedString { appendParts(block.parts, valueText) },
        style = bodyStyle(),
    )
}

/** 代码保留换行、不执行；长行横向滚动而不撑破消息宽度。 */
@Composable
internal fun CodeText(block: ModelBlock.Text) {
    val code = block.parts.joinToString("") { (it as? MessagePart.Text)?.text.orEmpty() }
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            // surfaceVariant 与页面背景同色，代码块改用卡片色并加细边框，深色下也能看出边界。
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .horizontalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        Text(
            code,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 14.sp,
                lineHeight = 22.sp,
            ),
            softWrap = false,
        )
    }
}

@Composable
internal fun HeadingText(block: ModelBlock.Heading) {
    val base = when (block.level) {
        1 -> MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, lineHeight = 24.sp)
        2 -> MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp, lineHeight = 23.sp)
        else -> MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp)
    }
    Text(block.title, style = base, fontWeight = if (block.level == 1) FontWeight.SemiBold else FontWeight.Medium)
}

@Composable
internal fun ListBlock(block: ModelBlock.BulletList, valueText: (String) -> String?) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.items.forEachIndexed { index, parts ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                // 前缀固定宽度形成悬挂缩进，换行后正文仍从同一列开始。
                Text(
                    if (block.ordered) "${index + 1}." else "•",
                    style = bodyStyle(),
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(24.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    buildAnnotatedString { appendParts(parts, valueText) },
                    style = bodyStyle(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun QuoteBlock(block: ModelBlock.Quote, valueText: (String) -> String?) {
    val line = MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(line, size = Size(2.dp.toPx(), size.height)) }
            .padding(start = 12.dp),
    ) {
        Text(
            buildAnnotatedString { appendParts(block.parts, valueText) },
            style = bodyStyle(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun bodyStyle() = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp)

/** 强调用 SemiBold（中文字体常缺 Medium 字重）；value 只取本地目录文本，缺失用占位符而不是猜值。 */
private fun AnnotatedString.Builder.appendParts(parts: List<MessagePart>, valueText: (String) -> String?) {
    parts.forEach { part ->
        when (part) {
            is MessagePart.Text ->
                if (part.bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part.text) }
                else append(part.text)
            is MessagePart.Value -> append(valueText(part.name) ?: "—")
        }
    }
}
