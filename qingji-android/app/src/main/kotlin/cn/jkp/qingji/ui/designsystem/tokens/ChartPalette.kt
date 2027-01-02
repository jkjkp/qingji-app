package cn.jkp.qingji.ui.designsystem.tokens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/** 数据标记独立于界面品牌色。明暗仅调整对比度，所有风格共用相同的色相顺序。 */
internal class ChartPalette private constructor(
    val expense: Color,
    val income: Color,
    val balance: Color,
    private val dark: Boolean,
) {
    fun balanceColor(value: Long, zero: Color): Color = when {
        value > 0 -> income
        value < 0 -> expense
        else -> zero
    }

    /** 相邻项先错开色相。超过一轮后按黄金比例分散明度，避免从首色原样循环。 */
    fun category(index: Int): Color {
        val round = index / hues.size
        // 每轮错开五个色位，避免第 13 项与第 1 项在环图首尾相接时同为蓝色。
        val base = hues[(index + 5 * round) % hues.size]
        val shade = (round * 0.618034f) % 1f
        val tint = if (dark) Color.White.copy(alpha = .12f + .40f * shade)
            else Color.Black.copy(alpha = .025f + .32f * shade)
        return tint.compositeOver(base)
    }

    companion object {
        private val hues = listOf(
            Color(0xFF3C73D9), Color(0xFFD65E23), Color(0xFF089681), Color(0xFF9761D2),
            Color(0xFFD34777), Color(0xFFA98508), Color(0xFF208EB4), Color(0xFF669332),
            Color(0xFF685DE0), Color(0xFFD54640), Color(0xFF218151), Color(0xFFB44CAC),
        )
        val Light = ChartPalette(Color(0xFFC05220), Color(0xFF087453), Color(0xFF355FC1), false)
        val Dark = ChartPalette(Color(0xFFFF995C), Color(0xFF54D4A6), Color(0xFF89B4FF), true)
        const val TrackAlpha = .07f
        const val SelectionAlpha = .11f
        const val FillAlpha = .16f
    }
}
