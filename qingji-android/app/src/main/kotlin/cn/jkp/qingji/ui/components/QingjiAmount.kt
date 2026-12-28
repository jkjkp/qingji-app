package cn.jkp.qingji.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 货币符号与符号取金额字号的比例；小数略小，整数仍是视觉重心。 */
internal const val AmountSymbolScale = 0.7f
internal const val AmountSignScale = 0.8f
internal const val AmountFractionScale = 0.86f

/** 金额文字统一使用等宽数字，不依赖风格包注入；按需随金额字号缩放符号和小数。 */
internal fun amountStyle(style: TextStyle, fontSize: TextUnit = style.fontSize): TextStyle =
    style.copy(fontSize = fontSize, fontFeatureSettings = "tnum")

internal fun subduedWeight(weight: FontWeight): FontWeight = when {
    weight.weight >= FontWeight.Bold.weight -> FontWeight.SemiBold
    weight.weight >= FontWeight.SemiBold.weight -> FontWeight.Medium
    weight.weight >= FontWeight.Medium.weight -> FontWeight.Normal
    else -> weight
}

internal fun styledAmount(text: String, style: TextStyle): AnnotatedString {
    val base = amountStyle(style)
    val unit = base.fontSize
    val symbolWeight = base.fontWeight?.let(::subduedWeight)
    return buildAnnotatedString {
        var start = 0
        if (text.isNotEmpty() && text[0] in "+−-") {
            withStyle(SpanStyle(fontSize = unit * AmountSignScale, fontWeight = symbolWeight)) {
                append(text[0])
            }
            start = 1
        }
        if (start < text.length && text[start] == '¥') {
            withStyle(SpanStyle(fontSize = unit * AmountSymbolScale, fontWeight = symbolWeight)) {
                append('¥')
            }
            start++
        }
        val rest = text.substring(start)
        val dot = rest.indexOf('.')
        val whole = if (dot < 0) rest else rest.substring(0, dot)
        val fraction = if (dot < 0) "" else rest.substring(dot)
        append(whole)
        if (fraction.isNotEmpty()) {
            withStyle(SpanStyle(fontSize = unit * AmountFractionScale)) { append(fraction) }
        }
    }
}

internal fun measureLabelWidth(style: TextStyle, text: String, measurer: TextMeasurer): Int =
    measurer.measure(text, style).size.width

internal fun measureAmountWidth(text: String, style: TextStyle, measurer: TextMeasurer): Int {
    val resolved = amountStyle(style)
    return measurer.measure(styledAmount(text, resolved), resolved, maxLines = 1, softWrap = false).size.width
}

/**
 * 在 [minFontSize] 与 [maxFontSize] 间以 [step] 逐级试算，返回最大可用字号。
 * 传入多条文字时取全部放得下的同一字号，用于并排的三栏金额。
 */
internal fun fitAmountFontSize(
    texts: List<String>,
    style: TextStyle,
    maxWidthPx: Int,
    minFontSize: TextUnit,
    maxFontSize: TextUnit = style.fontSize,
    step: TextUnit = 0.5.sp,
    measurer: TextMeasurer,
): TextUnit {
    var size = maxFontSize.value
    val floor = minFontSize.value
    while (size >= floor - 0.001f) {
        val candidate = amountStyle(style, size.sp)
        if (texts.all { measureAmountWidth(it, candidate, measurer) <= maxWidthPx }) return size.sp
        size -= step.value
    }
    return minFontSize
}

/** 统一金额文本：¥ 0.7×、正负号 0.8×、小数 0.86×，符号降一档字重，等宽数字。 */
@Composable
internal fun QingjiAmount(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = style.fontSize,
    textAlign: TextAlign = TextAlign.Start,
) {
    val resolved = amountStyle(style, fontSize)
    Text(
        text = styledAmount(text, resolved),
        modifier = modifier,
        color = color,
        style = resolved,
        maxLines = 1,
        softWrap = false,
        textAlign = textAlign,
    )
}

/** 在 [maxWidth] 内自动选字号的金额；达到最小仍放不下时由调用方换布局，不显示省略号。 */
@Composable
internal fun QingjiFittedAmount(
    text: String,
    style: TextStyle,
    color: Color,
    maxWidth: Dp,
    minFontSize: TextUnit,
    modifier: Modifier = Modifier,
    maxFontSize: TextUnit = style.fontSize,
    step: TextUnit = 0.5.sp,
    textAlign: TextAlign = TextAlign.Start,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widthPx = with(density) { maxWidth.coerceAtLeast(0.dp).roundToPx() }
    val fontSize = remember(text, style, widthPx, minFontSize, maxFontSize, step, density.density, density.fontScale, measurer) {
        fitAmountFontSize(listOf(text), style, widthPx, minFontSize, maxFontSize, step, measurer)
    }
    QingjiAmount(text, style, color, modifier, fontSize = fontSize, textAlign = textAlign)
}
