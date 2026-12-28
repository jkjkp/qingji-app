package cn.jkp.qingji.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.smallMetadata

/** 粉彩胶囊底色与文字色；记账类别与想法标签共用。 */
data class QingjiChipColors(val container: Color, val content: Color)

/** 按名称稳定取色，同一名称在列表、卡片与摘要里保持同一种语义色板。 */
@Composable
fun qingjiChipColors(name: String): QingjiChipColors {
    val palette = QingjiDesign.colors.chipPalette
    val index = (name.hashCode() % palette.size + palette.size) % palette.size
    val tone = palette[index]
    return QingjiChipColors(tone.container, tone.content)
}

@Composable
fun QingjiChip(text: String, colors: QingjiChipColors, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(QingjiDesign.shapes.chipRadius)
    Box(
        modifier = modifier.background(colors.container, shape).padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = text, color = colors.content,
            style = MaterialTheme.typography.smallMetadata,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 可点选的粉彩胶囊：选中用 2dp 深色描边区分，颜色仍按名称取，不改成主色黑底。 */
@Composable
fun QingjiSelectableChip(
    text: String,
    selected: Boolean,
    colors: QingjiChipColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(QingjiDesign.shapes.chipRadius)
    Surface(
        onClick = onClick,
        shape = shape,
        color = colors.container,
        contentColor = colors.content,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.content else Color.Transparent),
        modifier = modifier.heightIn(min = 48.dp).semantics { this.selected = selected },
    ) {
        Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(
                text = text, style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
