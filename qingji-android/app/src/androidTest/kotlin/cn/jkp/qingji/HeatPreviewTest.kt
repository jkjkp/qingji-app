package cn.jkp.qingji

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.activity.HeatmapRange
import cn.jkp.qingji.domain.activity.heatmapRange
import cn.jkp.qingji.ui.mine.ActivityHeatmapCard
import cn.jkp.qingji.ui.theme.QingjiTheme
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class HeatPreviewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lightHeatmapMatchesLegend() = checkColors(dark = false)

    @Test fun darkHeatmapMatchesLegend() = checkColors(dark = true)

    private fun checkColors(dark: Boolean) {
        val monday = LocalDate.of(2026, 12, 7)
        val range = HeatmapRange(monday, monday.plusDays(13))
        val samples = listOf(0, 1, 2, 3, 4, 6, 10, 15, 25, 40)
        val counts = samples.indices.associate { monday.plusDays(it.toLong()) to samples[it] }
        compose.setContent {
            QingjiTheme(dark) { ActivityHeatmapCard(counts, range, range.end, {}, {}) }
        }
        compose.onNodeWithText("近 12 个月 · 活跃 9 天 · 共 106 次").assertIsDisplayed()
        val grid = compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true)
            .fetchSemanticsNode().boundsInRoot
        val less = compose.onNodeWithText("少").fetchSemanticsNode().boundsInRoot
        val more = compose.onNodeWithText("多").fetchSemanticsNode().boundsInRoot
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val step = grid.height / 7
        val colors = samples.indices.map { index ->
            val x = grid.left + (index / 7 + .5f) * step
            val y = grid.top + (index % 7 + .5f) * step
            val color = pixels[x.toInt(), y.toInt()]
            val legendX = less.right + (index + .5f) * (more.left - less.right) / samples.size
            assertEquals("次数 ${samples[index]}", color, pixels[legendX.toInt(), less.center.y.toInt()])
            if (samples[index] >= 15) {
                // 高频格仍应有鲜明紫色，避免混入文字色后趋近黑白。
                assertTrue("高频色偏暗或发灰 $color", color.blue >= .7f && color.blue - color.green >= .2f)
            }
            color.luminance()
        }
        colors.zipWithNext().forEach { (a, b) -> assertTrue(if (dark) a < b else a > b) }
    }

    @Test fun emptyHeatmapShowsNoActivitySummary() {
        val today = LocalDate.of(2026, 12, 17)
        compose.setContent {
            QingjiTheme { ActivityHeatmapCard(emptyMap(), heatmapRange(today), today, {}, {}) }
        }
        compose.onNodeWithText("近 12 个月 · 还没有活动").assertIsDisplayed()
    }

    @Test fun inspectDragLeaveReturnAndRelease() {
        val today = LocalDate.of(2026, 12, 17)
        var opened: LocalDate? = null
        compose.setContent {
            QingjiTheme {
                Box(Modifier.fillMaxSize().testTag("page").padding(top = 64.dp)) {
                    ActivityHeatmapCard(mapOf(today to 17), heatmapRange(today), today, {}, { opened = it })
                }
            }
        }
        fun legend() = compose.onNodeWithText("多").fetchSemanticsNode().boundsInRoot
        val originalLegend = legend()
        val page = compose.onNodeWithTag("page")
        val bounds = compose.onNodeWithContentDescription("最近十二个月活动热力图", substring = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(with(compose.density) { 140.dp.toPx() }, bounds.height, 1f)
        val step = bounds.height / 7
        val point = Offset(bounds.right - with(compose.density) { 32.dp.toPx() } - step / 2, bounds.center.y)
        page.performTouchInput {
            down(point)
            advanceEventTime(750)
            moveTo(point)
        }
        compose.onNodeWithText("17 次活动").assertIsDisplayed()
        assertEquals(originalLegend, legend())
        page.performTouchInput { moveTo(point - Offset(step * 2, step)) }
        compose.onNodeWithText("12月2日 周三").assertIsDisplayed()
        compose.onNodeWithText("无活动").assertIsDisplayed()
        page.performTouchInput { moveTo(point.copy(y = bounds.top - step)) }
        compose.onNodeWithText("无活动").assertDoesNotExist()
        page.performTouchInput { moveTo(point) }
        compose.onNodeWithText("17 次活动").assertIsDisplayed()
        page.performTouchInput { up() }
        compose.onNodeWithText("17 次活动").assertDoesNotExist()
        compose.runOnIdle { assertNull(opened) }
    }
}
