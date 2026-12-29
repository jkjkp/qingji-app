package cn.jkp.qingji.ui.mine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.domain.activity.HeatmapRange
import cn.jkp.qingji.domain.activity.heatmapDayAt
import cn.jkp.qingji.domain.activity.heatmapLevel
import cn.jkp.qingji.ui.components.QingjiSurface
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign
import cn.jkp.qingji.ui.theme.QingjiSpacing
import cn.jkp.qingji.ui.theme.smallMetadata
import java.time.LocalDate

/** 「我的」页活动热力图卡：12 个月点阵、档位图例与长按预览。 */
@Composable
internal fun ActivityHeatmapCard(
    counts: Map<LocalDate, Int>,
    range: HeatmapRange,
    date: LocalDate,
    onDayChange: (LocalDate) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val colors = QingjiDesign.colors.heatmapScale
    val activeDays = counts.count { it.value > 0 }
    val total = counts.values.sum()
    Column(Modifier.fillMaxWidth()) {
        // 仿 GitHub 贡献图：摘要置于卡片外上方、与卡片左缘对齐，作为图表标题。
        Text(
            if (total == 0) "近 12 个月 · 还没有活动" else "近 12 个月 · 活跃 $activeDays 天 · 共 $total 次",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(QingjiSpacing.GapSm))
        QingjiSurface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(QingjiSpacing.CardPadding)) {
                // 浮窗锚点和图表共用一个布局位置，避免列间距将图例向下挤。
                Box { Heatmap(counts, range, date, colors, onDayChange, onOpenDay) }
                Spacer(Modifier.height(QingjiSpacing.GapSm))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text("少", style = MaterialTheme.typography.smallMetadata, color = muted)
                    colors.forEach { color ->
                        Box(
                            Modifier.padding(horizontal = 2.dp).size(12.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(color),
                        )
                    }
                    Text("多", style = MaterialTheme.typography.smallMetadata, color = muted)
                }
            }
        }
    }
}

private val HeatCellSize = 16.dp
private val HeatCellGap = 4.dp
private val HeatCellRadius = 4.dp

@Composable
private fun Heatmap(
    counts: Map<LocalDate, Int>, range: HeatmapRange, selected: LocalDate, fillColors: List<Color>,
    onDayChange: (LocalDate) -> Unit, onOpenDay: (LocalDate) -> Unit,
) {
    var preview by remember(range) { mutableStateOf<HeatPreview?>(null) }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val haptics = LocalHapticFeedback.current
    val tap by rememberUpdatedState<(LocalDate) -> Unit> { onDayChange(it); onOpenDay(it) }
    val start = remember(range) { range.start.minusDays((range.start.dayOfWeek.value - 1).toLong()) }
    val columns = remember(range) { ((range.end.toEpochDay() - start.toEpochDay()) / 7 + 1).toInt() }
    val scroll = rememberScrollState()
    LaunchedEffect(Unit) { scroll.scrollTo(scroll.maxValue) }
    val outline = MaterialTheme.colorScheme.onSurface
    val density = LocalDensity.current
    val step = HeatCellSize + HeatCellGap
    val headerHeight = 24.dp * density.fontScale.coerceAtLeast(1f)
    val stepPx = with(density) { step.toPx() }
    val chartWidth = step * columns + 32.dp
    val monthLabels = remember(start, columns) {
        buildMap {
            for (week in 0 until columns) {
                val day = start.plusDays(week * 7L)
                if (day.dayOfMonth <= 7) put(week, "${day.monthValue}月")
            }
        }
    }
    // 预计算格子档位，-1 表示越界。滑动与选中变化不再重算日期。
    val levels = remember(counts, range, start, columns) {
        IntArray(columns * 7) { index ->
            val day = start.plusDays((index / 7) * 7L + (index % 7))
            if (day in range.start..range.end) heatmapLevel(counts[day] ?: 0) else -1
        }
    }
    val highlighted = preview?.day ?: selected
    val selectedIndex = remember(highlighted, range, start, columns) {
        if (highlighted !in range.start..range.end) -1 else {
            val offset = highlighted.toEpochDay() - start.toEpochDay()
            val column = (offset / 7).toInt()
            val row = (offset % 7).toInt()
            if (column in 0 until columns && row in 0..6) column * 7 + row else -1
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.padding(top = headerHeight)) {
            listOf("一", "", "三", "", "五", "", "日").forEach {
                Box(Modifier.height(step), contentAlignment = Alignment.Center) {
                    Text(it, style = MaterialTheme.typography.smallMetadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Column(Modifier.horizontalScroll(scroll)) {
            Row(Modifier.width(chartWidth).height(headerHeight)) {
                repeat(columns) { week ->
                    val label = monthLabels[week]
                    if (label == null) {
                        Spacer(Modifier.width(step))
                    } else {
                        Box(
                            Modifier.width(step).graphicsLayer {
                                // 滚动偏移只在图层阶段读取，避免横滑时触发整页重组。
                                alpha = if (week * stepPx >= scroll.value) 1f else 0f
                            },
                        ) {
                            Text(
                                label, Modifier.requiredWidth(40.dp * density.fontScale),
                                style = MaterialTheme.typography.smallMetadata, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Canvas(Modifier.size(chartWidth, step * 7)
                .onGloballyPositioned { coordinates = it }
                .pointerInput(range, stepPx) {
                    heatmapGestures(
                        coordinates = { coordinates },
                        dayAt = { heatmapDayAt(it.x, it.y, stepPx, start, range, columns) },
                        haptics = haptics, onTap = { tap(it) }, onPreview = { preview = it },
                    )
                }
                .semantics {
                    contentDescription = "最近十二个月活动热力图，点格子查看当天操作，长按滑动预览活动"
                    stateDescription = heatDate(selected) + "，" + activityCountText(counts[selected])
                    onClick("查看当天操作") { onOpenDay(selected); true }
                    customActions = buildList {
                        if (selected > range.start) add(CustomAccessibilityAction("前一天") {
                            onDayChange(selected.minusDays(1)); true
                        })
                        if (selected < range.end) add(CustomAccessibilityAction("后一天") {
                            onDayChange(selected.plusDays(1)); true
                        })
                    }
                }) {
                val cell = HeatCellSize.toPx()
                val inset = HeatCellGap.toPx() / 2f
                val corner = CornerRadius(HeatCellRadius.toPx())
                val cellSize = Size(cell, cell)
                val stroke = Stroke(1.dp.toPx())
                for (column in 0 until columns) {
                    val x = column * stepPx + inset
                    for (row in 0 until 7) {
                        val index = column * 7 + row
                        val level = levels[index]
                        if (level < 0) continue
                        val topLeft = Offset(x, row * stepPx + inset)
                        drawRoundRect(fillColors[level], topLeft, cellSize, corner)
                        if (index == selectedIndex) drawRoundRect(outline, topLeft, cellSize, corner, style = stroke)
                    }
                }
            }
        }
    }
    HeatPreviewPopup(preview, counts)
}
