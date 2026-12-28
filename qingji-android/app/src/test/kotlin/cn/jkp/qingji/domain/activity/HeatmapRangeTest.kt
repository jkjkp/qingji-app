package cn.jkp.qingji.domain.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class HeatmapRangeTest {
    @Test fun colorLevelsPreserveLowCountsAndSeparateBusyDays() {
        val ranges = listOf(0..0, 1..1, 2..2, 3..3, 4..5, 6..9, 10..14, 15..24, 25..39, 40..Int.MAX_VALUE)
        ranges.forEachIndexed { level, range ->
            assertEquals(level, heatmapLevel(range.first))
            assertEquals(level, heatmapLevel(range.last))
        }
        assertEquals(0, heatmapLevel(-1))
    }

    @Test fun rangeCoversTwelveMonthsEndingToday() {
        val range = heatmapRange(LocalDate.of(2026, 12, 11))
        assertEquals(LocalDate.of(2025, 12, 12), range.start)
        assertEquals(LocalDate.of(2026, 12, 11), range.end)
    }

    @Test fun leapDayTodayStillStartsOneYearBack() {
        assertEquals(LocalDate.of(2023, 3, 1), heatmapRange(LocalDate.of(2024, 2, 29)).start)
    }

    @Test fun scopeMapsToKinds() {
        assertEquals(ActivityKind.ALL, heatScopeKinds("全部"))
        assertEquals(listOf(ActivityKind.TASK), heatScopeKinds("待办"))
        assertEquals(listOf(ActivityKind.LEDGER), heatScopeKinds("账目"))
        assertEquals(listOf(ActivityKind.IDEA), heatScopeKinds("想法"))
        assertEquals(ActivityKind.ALL, heatScopeKinds("未知"))
    }

    @Test fun heatmapDayAtMapsTapToDayAndRejectsOutOfRange() {
        val start = LocalDate.of(2026, 1, 5) // 周一
        val range = HeatmapRange(start, LocalDate.of(2026, 1, 20))
        val step = 16f
        val columns = 3
        assertEquals(start, heatmapDayAt(2f, 2f, step, start, range, columns))
        assertEquals(LocalDate.of(2026, 1, 18), heatmapDayAt(20f, 6 * step + 3f, step, start, range, columns))
        assertEquals(LocalDate.of(2026, 1, 20), heatmapDayAt(2 * step + 1f, step + 1f, step, start, range, columns))
        // 范围外、负坐标、列/行越界、步长为 0 均忽略。
        assertNull(heatmapDayAt(2 * step + 1f, 3 * step + 1f, step, start, range, columns))
        assertNull(heatmapDayAt(-1f, 0f, step, start, range, columns))
        assertNull(heatmapDayAt(columns * step, 0f, step, start, range, columns))
        assertNull(heatmapDayAt(0f, 7 * step, step, start, range, columns))
        assertNull(heatmapDayAt(0f, 0f, 0f, start, range, columns))
    }
}
