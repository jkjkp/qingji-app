package cn.jkp.qingji.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import cn.jkp.qingji.AppUiPacks
import cn.jkp.qingji.domain.structured.CatalogCell
import cn.jkp.qingji.domain.structured.CatalogView
import cn.jkp.qingji.domain.structured.ChartStyle
import cn.jkp.qingji.domain.structured.ViewKind
import cn.jkp.qingji.ui.designsystem.tokens.ChartPalette
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChartColorsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun allStylesRenderDataColorsWhenSwitchingPacksAndBrightness() {
        val spec = mutableStateOf(AppUiPacks.all.first().themeSpec(false))
        val style = mutableStateOf(ChartStyle.Pie)
        compose.setContent {
            QingjiTheme(spec = spec.value) {
                Surface { Column { ChartBlock(sample(style.value), style.value) } }
            }
        }
        for (pack in AppUiPacks.all) for (dark in listOf(false, true)) {
            val palette = if (dark) ChartPalette.Dark else ChartPalette.Light
            for (kind in ChartStyle.entries) {
                compose.runOnIdle {
                    spec.value = pack.themeSpec(dark)
                    style.value = kind
                }
                val tag = when (kind) {
                    ChartStyle.Pie -> "structured-pie"
                    ChartStyle.Bar -> "structured-chart"
                    else -> "trendChart"
                }
                val expected = when (kind) {
                    ChartStyle.Pie, ChartStyle.Bar -> List(6, palette::category)
                    ChartStyle.Line -> listOf(palette.expense)
                    else -> listOf(palette.income, palette.expense)
                }
                assertColors(tag, expected, "${pack.meta.id}-$dark-$kind")
            }
        }
    }

    @Test fun tinyLastSliceAndExtendedPaletteRemainVisible() {
        val values = mutableStateOf(listOf(4816L, 2468L, 1768L, 814L, 117L, 17L))
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                val view = sample(ChartStyle.Pie).copy(rows = values.value.mapIndexed { i, n ->
                    listOf(CatalogCell.Text("分类 ${i + 1}"), CatalogCell.Amount(n), CatalogCell.Amount(n))
                })
                Surface { Column(Modifier.verticalScroll(rememberScrollState())) { ChartBlock(view, ChartStyle.Pie) } }
            }
        }
        val ring = compose.onNodeWithTag("structured-pie")
        val pixels = ring.captureToImage().toPixelMap()
        // 最后 0.17% 在十二点左侧，窄于两个像素时抗锯齿会混入底色。验证仍有金色而非纯白。
        assertTrue((1 until pixels.height / 6).any { y ->
            val color = pixels[pixels.width / 2 - 1, y]
            color.red - color.blue > .1f
        })
        compose.runOnIdle { values.value = List(12) { 770L } + 760L }
        assertColors("structured-pie", List(13, ChartPalette.Light::category), "extended")
    }

    private fun assertColors(tag: String, expected: List<Color>, label: String) {
        val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val colors = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(colors, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (color in expected) assertTrue("$label missing $color", color.toArgb() in colors)
    }

    private fun sample(style: ChartStyle): CatalogView {
        val categories = style == ChartStyle.Pie || style == ChartStyle.Bar
        val grouped = style == ChartStyle.Grouped
        val net = style == ChartStyle.Diverging
        val names = listOf("餐饮", "订阅", "购物", "居住", "娱乐", "其他")
        val values = listOf(4500L, 2400L, 1500L, 900L, 500L, 200L)
        return CatalogView(
            alias = if (categories) "categories" else if (grouped) "cash_flow" else if (net) "balance" else "expense_trend",
            label = if (categories) "分类支出" else if (grouped) "收支对比" else if (net) "每月结余" else "每月支出",
            allows = setOf(ViewKind.Chart), styles = setOf(style),
            columns = if (grouped) listOf("name", "expense", "income") else listOf("name", "amount", "share"),
            formats = if (categories) mapOf("share" to "basis_points") else emptyMap(),
            rows = values.mapIndexed { i, value ->
                val amount = if (categories) value else values[(i * 5 + 3) % values.size]
                listOf(CatalogCell.Text(if (categories) names[i] else "${i + 1}月"),
                    CatalogCell.Amount(if (net && i % 2 == 0) -amount else amount), CatalogCell.Amount(value))
            },
        )
    }
}
