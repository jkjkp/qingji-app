package cn.jkp.qingji.ui.pack

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import cn.jkp.qingji.AppUiPacks
import cn.jkp.qingji.domain.structured.MAX_VIEW_ROWS
import cn.jkp.qingji.ui.designsystem.tokens.ChartPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartPaletteTest {
    @Test fun categoriesNeverRepeatWithinOneView() {
        for (palette in listOf(ChartPalette.Light, ChartPalette.Dark)) {
            val colors = List(MAX_VIEW_ROWS, palette::category)
            assertEquals(MAX_VIEW_ROWS, colors.map { it.toArgb() }.distinct().size)
            assertTrue(colors.all { it.alpha == 1f && it.saturationRange() > .15f })
            assertTrue(colors[0].blue > colors[0].red && colors[12].blue < colors[12].red)
            assertEquals(3, setOf(palette.expense, palette.income, palette.balance).size)
        }
    }

    private fun Color.saturationRange() = maxOf(red, green, blue) - minOf(red, green, blue)

    @Test fun marksRemainVisibleOnCardsTracksSelectionsAndAreaFills() {
        for (pack in AppUiPacks.all) for (dark in listOf(false, true)) {
            val scheme = pack.themeSpec(dark).colorScheme
            val palette = if (dark) ChartPalette.Dark else ChartPalette.Light
            val card = scheme.surface
            val track = scheme.onSurface.copy(alpha = ChartPalette.TrackAlpha).compositeOver(card)
            val selection = scheme.onSurface.copy(alpha = ChartPalette.SelectionAlpha).compositeOver(card)
            fun check(color: Color, background: Color, minimum: Float = 3f) {
                val a = color.luminance() + .05f
                val b = background.luminance() + .05f
                val ratio = maxOf(a, b) / minOf(a, b)
                assertTrue("${pack.meta.id}/$dark $color on $background = $ratio", ratio >= minimum)
            }
            repeat(MAX_VIEW_ROWS) {
                val color = palette.category(it)
                check(color, card)
                check(color, track)
            }
            for (color in listOf(palette.expense, palette.income, palette.balance)) {
                check(color, card, 4.5f)
                check(color, track)
                check(color, selection)
                check(color, color.copy(alpha = ChartPalette.FillAlpha).compositeOver(card))
            }
        }
    }
}
