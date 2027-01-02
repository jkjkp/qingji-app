package cn.jkp.qingji.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.ledger.*
import cn.jkp.qingji.ui.designsystem.tokens.ChartPalette
import cn.jkp.qingji.ui.theme.chartPalette
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.*

/** A shared scale for both bars. Decimal steps keep sub-yuan and very large ticks distinct. */
internal fun chartTicks(values: List<Long>): List<BigDecimal> {
    val high = maxOf(0L, values.max()).toBigDecimal()
    val low = minOf(0L, values.min()).toBigDecimal()
    val span = high - low
    if (span.signum() == 0) return listOf(-100, 0, 100).map { it.toBigDecimal() }
    val raw = span.divide(4.toBigDecimal(), 0, RoundingMode.UP)
    val power = BigDecimal.TEN.pow(raw.precision() - 1)
    val step = listOf(1, 2, 3, 4, 5, 6, 8, 10).first { power * it.toBigDecimal() >= raw }.toBigDecimal() * power
    val first = low.divide(step, 0, RoundingMode.FLOOR).toInt()
    val last = high.divide(step, 0, RoundingMode.CEILING).toInt()
    return (first..last).map { step * it.toBigDecimal() }
}

private fun axisText(fen: BigDecimal): String {
    val yuan = fen.abs().movePointLeft(2)
    val (power, unit) = when {
        yuan >= BigDecimal("1E12") -> 12 to "万亿"
        yuan >= BigDecimal("1E8") -> 8 to "亿"
        yuan >= BigDecimal("1E4") -> 4 to "万"
        else -> 0 to ""
    }
    val sign = if (fen.signum() < 0) "−" else ""
    return sign + yuan.movePointLeft(power).stripTrailingZeros().toPlainString() + unit
}

/** 数值以分传入。并列柱共享刻度，value 为支出，income 为收入。 */
internal data class TrendPoint(val label: String, val caption: String, val value: Long, val income: Long = 0)

@Composable
internal fun TrendCanvas(
    points: List<TrendPoint>, metric: TrendMetric, selected: Int, onSelect: (Int) -> Unit,
    title: String, bars: Boolean = metric == TrendMetric.COMPARE || metric == TrendMetric.NET,
) {
    val palette = chartPalette()
    val line = when (metric) {
        TrendMetric.INCOME -> palette.income
        TrendMetric.NET -> palette.balance
        else -> palette.expense
    }
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodySmall.copy(color = colors.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val ticks = remember(points, metric) {
        chartTicks(points.map { if (metric == TrendMetric.COMPARE) maxOf(it.value, it.income) else it.value })
    }
    val axis = remember(ticks, style, measurer) { ticks.map { measurer.measure(axisText(it), style) } }
    val density = LocalDensity.current
    val gutter = axis.maxOf { it.size.width } + with(density) { 8.dp.toPx() }
    val labelHeight = axis.first().size.height.toFloat()
    val count = points.size
    val dates = remember(points, measurer, style) { points.map { measurer.measure(it.label, style) } }
    val inset = with(density) { 6.dp.toPx() }
    fun indexAt(x: Float, width: Int): Int {
        val ratio = (x - gutter - inset) / (width - gutter - inset * 2).coerceAtLeast(1f)
        return (if (bars) floor(ratio * count).toInt() else (ratio * (count - 1)).roundToInt())
            .coerceIn(0, count - 1)
    }
    val select by rememberUpdatedState(onSelect)
    val description = title + (if (bars) "柱状图" else "折线图") + "，金额单位元，可用下方按钮逐段查看"
    Canvas(
        Modifier.fillMaxWidth().height(maxOf(196.dp, with(density) { (labelHeight * (ticks.size + 2)).toDp() }))
            .testTag("trendChart").semantics { contentDescription = description }
            .pointerInput(points, bars, gutter) { detectTapGestures { select(indexAt(it.x, size.width)) } }
            .pointerInput(points, bars, gutter) {
                detectHorizontalDragGestures(
                    onDragStart = { select(indexAt(it.x, size.width)) },
                    onHorizontalDrag = { change, _ -> select(indexAt(change.position.x, size.width)) },
                )
            },
    ) {
        val width = (size.width - gutter - inset * 2).coerceAtLeast(1f)
        val slot = width / count
        val top = labelHeight / 2 + 2.dp.toPx()
        val bottom = size.height - labelHeight - 10.dp.toPx() - labelHeight / 2
        val low = ticks.first().toDouble()
        val span = ticks.last().toDouble() - low
        // Only pixel coordinates use floating point. The values and tick labels remain exact.
        fun y(value: Double) = bottom - ((value - low) / span).toFloat() * (bottom - top)
        fun x(i: Int) = gutter + inset + if (count == 1 || bars) slot * (i + .5f) else width * i / (count - 1)
        val zero = y(0.0)
        ticks.forEachIndexed { i, tick ->
            val pos = y(tick.toDouble())
            val label = axis[i]
            drawText(label, topLeft = Offset(gutter - 8.dp.toPx() - label.size.width, pos - labelHeight / 2))
            drawLine(if (tick.signum() == 0) colors.onSurfaceVariant else colors.outlineVariant,
                Offset(gutter, pos), Offset(size.width, pos), if (tick.signum() == 0) 1.4.dp.toPx() else 1.dp.toPx())
        }
        val maxLabels = (width / (dates.maxOf { it.size.width } + 12.dp.toPx())).toInt().coerceIn(1, 5)
        val labels = minOf(count, maxLabels)
        repeat(labels) {
            val i = if (labels == 1) selected else (it * (count - 1f) / (labels - 1)).roundToInt()
            val text = dates[i]
            val left = (x(i) - text.size.width / 2f).coerceIn(0f, (size.width - text.size.width).coerceAtLeast(0f))
            drawText(text, topLeft = Offset(left, size.height - labelHeight))
        }
        if (bars) {
            val pair = metric == TrendMetric.COMPARE
            val barWidth = if (pair) minOf(18.dp.toPx(), slot * .35f) else minOf(24.dp.toPx(), slot * .62f)
            fun bar(center: Float, value: Long, color: Color) {
                val edge = y(value.toDouble())
                drawRect(color, Offset(center - barWidth / 2, minOf(zero, edge)), Size(barWidth, abs(edge - zero)))
            }
            val highlight = minOf(slot, 64.dp.toPx())
            drawRect(colors.onSurface.copy(alpha = ChartPalette.SelectionAlpha), Offset(x(selected) - highlight / 2, top),
                Size(highlight, bottom - top))
            points.forEachIndexed { i, point ->
                if (pair) {
                    bar(x(i) - barWidth * .58f, point.value, palette.expense)
                    bar(x(i) + barWidth * .58f, point.income, palette.income)
                } else {
                    val value = point.value
                    bar(x(i), value, palette.balanceColor(value, colors.onSurface))
                }
            }
        } else {
            fun point(i: Int) = Offset(x(i), y(points[i].value.toDouble()))
            if (count > 1) {
                val path = Path().apply {
                    moveTo(x(0), point(0).y)
                    for (i in 1 until count) lineTo(x(i), point(i).y)
                }
                drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                path.lineTo(x(count - 1), zero)
                path.lineTo(x(0), zero)
                path.close()
                drawPath(path, line.copy(alpha = ChartPalette.FillAlpha))
            }
            drawLine(line, Offset(x(selected), top), Offset(x(selected), bottom), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            drawCircle(colors.surface, 4.dp.toPx(), point(selected))
            drawCircle(line, 4.dp.toPx(), point(selected), style = Stroke(2.dp.toPx()))
        }
    }
}
