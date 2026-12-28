package cn.jkp.qingji.domain.activity

import java.time.LocalDate

/** 最近 12 个月：含今天，起点为一年前的次日。 */
data class HeatmapRange(val start: LocalDate, val end: LocalDate)

fun heatmapRange(today: LocalDate) = HeatmapRange(today.minusYears(1).plusDays(1), today)

// 固定分界让不同日期和统计口径下的相同次数始终对应同一档。
private val heatLevelStarts = intArrayOf(0, 1, 2, 3, 4, 6, 10, 15, 25, 40)

internal fun heatmapLevel(count: Int): Int = heatLevelStarts.indexOfLast { count >= it }.coerceAtLeast(0)

/**
 * 点击坐标（画布局部，[stepPx] 为绘制时的方块边长与间距之和）反算日期。
 * 越界或落在统计范围外返回 null：宁可无反应，不能跳错一天。
 */
fun heatmapDayAt(
    x: Float, y: Float, stepPx: Float, start: LocalDate, range: HeatmapRange, columns: Int,
): LocalDate? {
    if (stepPx <= 0f || x < 0f || y < 0f) return null
    val column = (x / stepPx).toInt()
    val row = (y / stepPx).toInt()
    if (column !in 0 until columns || row !in 0..6) return null
    return start.plusDays(column * 7L + row).takeIf { it in range.start..range.end }
}

/** 设置页口径文案 → 事件类别；未知文案按“全部”。 */
fun heatScopeKinds(scope: String): List<String> = when (scope) {
    "待办" -> listOf(ActivityKind.TASK)
    "账目" -> listOf(ActivityKind.LEDGER)
    "想法" -> listOf(ActivityKind.IDEA)
    else -> ActivityKind.ALL
}
