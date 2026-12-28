package cn.jkp.qingji.ui.mine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.ui.components.QingjiOutlinedButton
import cn.jkp.qingji.ui.theme.QingjiSpacing

@Composable
internal fun DayActivityEmpty(scope: String, showToday: Boolean, onToday: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = QingjiSpacing.GapLg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EmptyCalendar()
        Text(
            if (scope == "全部") "当天暂无操作" else "当天暂无${scope}操作",
            Modifier.padding(top = QingjiSpacing.GapLg),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            "新增、修改和删除都会显示在这里",
            Modifier.padding(top = QingjiSpacing.GapXs),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (showToday) QingjiOutlinedButton("回到今天", onToday, Modifier.padding(top = QingjiSpacing.GapLg))
    }
}

/** 装饰性日历沿用热力图的圆角方格和主题色，不映射实际活动数据。 */
@Composable
private fun EmptyCalendar() {
    val accent = MaterialTheme.colorScheme.tertiary
    val paper = MaterialTheme.colorScheme.surface
    Canvas(Modifier.size(112.dp, 88.dp)) {
        val corner = CornerRadius(10.dp.toPx())
        val page = Size(68.dp.toPx(), 62.dp.toPx())
        val origin = Offset(22.dp.toPx(), 14.dp.toPx())
        rotate(8f) {
            drawRoundRect(accent.copy(alpha = .15f), origin + Offset(4.dp.toPx(), 3.dp.toPx()), page, corner)
        }
        rotate(-5f) {
            drawRoundRect(paper, origin, page, corner)
            drawRoundRect(accent.copy(alpha = .45f), origin, page, corner, style = Stroke(1.5.dp.toPx()))
            for (x in listOf(38.dp, 74.dp)) {
                drawLine(accent, Offset(x.toPx(), 9.dp.toPx()), Offset(x.toPx(), 21.dp.toPx()),
                    strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            }
            val cell = Size(8.dp.toPx(), 8.dp.toPx())
            val radius = CornerRadius(2.dp.toPx())
            repeat(12) { index ->
                val position = Offset((34 + index % 4 * 12).dp.toPx(), (31 + index / 4 * 12).dp.toPx())
                if (index == 6) {
                    drawRoundRect(accent, position, cell, radius, style = Stroke(1.5.dp.toPx()))
                } else {
                    drawRoundRect(accent.copy(alpha = .16f), position, cell, radius)
                }
            }
        }
    }
}
