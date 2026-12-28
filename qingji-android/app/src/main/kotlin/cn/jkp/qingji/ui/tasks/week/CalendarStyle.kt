package cn.jkp.qingji.ui.tasks.week

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.task.WeekEntry

@Composable
internal fun WeekEntry.tint(): Color = when {
    done -> MaterialTheme.colorScheme.outline
    rgb != null -> Color(rgb or 0xFF000000.toInt())
    else -> MaterialTheme.colorScheme.outline
}

@Composable
internal fun Modifier.scheduleStyle(entry: WeekEntry, grid: Boolean = false): Modifier {
    val tint = entry.tint()
    val radius = if (grid) 8.dp else 4.dp
    val base = background(tint.copy(alpha = if (entry.done) .08f else if (grid) .14f else .21f), RoundedCornerShape(radius))
    if (!entry.tentative) return base
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    return base.drawWithContent {
        drawContent()
        drawRoundRect(outline, cornerRadius = CornerRadius(radius.toPx()),
            style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
    }
}
