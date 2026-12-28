package cn.jkp.qingji.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R10：跟随判定与表格复制文本，均不包含内部字段。 */
class MessageOpsTest {

    @Test fun followsOnlyWhenLastItemIsVisible() {
        assertTrue(followsBottom(0, 1))
        assertTrue(followsBottom(4, 5))
        assertFalse(followsBottom(3, 5))
        assertFalse(followsBottom(null, 5))
        assertFalse(followsBottom(0, 0))
    }

    @Test fun latestDistanceOnlyMeasuresVisibleTail() {
        val padded = 300
        assertEquals(0, latestDistancePx(10, 9, 1700, 2000, padded, canScrollForward = false))
        assertEquals(0, latestDistancePx(10, 9, 1700, 2000, padded, canScrollForward = true))
        assertEquals(50, latestDistancePx(10, 9, 1750, 2000, padded, canScrollForward = true))
        assertEquals(150, latestDistancePx(10, 9, 1850, 2000, padded, canScrollForward = true))
        assertEquals(Int.MAX_VALUE, latestDistancePx(10, 8, 1900, 2000, padded, canScrollForward = true))
        assertEquals(0, latestDistancePx(0, null, 0, 2000, padded, canScrollForward = false))
    }

    @Test fun snapToLatestOnlyWhenBottomSpaceGrewFromNearLatest() {
        assertTrue(shouldSnapToLatest(50, 1000, 800, scrolling = false, tailUnchanged = true, tolerancePx = 100))
        assertFalse(shouldSnapToLatest(150, 1000, 800, scrolling = false, tailUnchanged = true, tolerancePx = 100))
        assertFalse(shouldSnapToLatest(Int.MAX_VALUE, 1000, 800, scrolling = false, tailUnchanged = true, tolerancePx = 100))
        assertFalse(shouldSnapToLatest(50, 1000, 1200, scrolling = false, tailUnchanged = true, tolerancePx = 100))
        assertFalse(shouldSnapToLatest(50, 1000, 800, scrolling = true, tailUnchanged = true, tolerancePx = 100))
        assertFalse(shouldSnapToLatest(50, 1000, 800, scrolling = false, tailUnchanged = false, tolerancePx = 100))
    }

    @Test fun retrySnapUntilLayoutCatchesUp() {
        assertTrue(shouldRetrySnap(true, hasChat = true, distancePx = 252, scrolling = false, tailUnchanged = true))
        assertFalse(shouldRetrySnap(false, hasChat = true, distancePx = 252, scrolling = false, tailUnchanged = true))
        assertFalse(shouldRetrySnap(true, hasChat = true, distancePx = 0, scrolling = false, tailUnchanged = true))
        assertFalse(shouldRetrySnap(true, hasChat = true, distancePx = 252, scrolling = true, tailUnchanged = true))
        assertFalse(shouldRetrySnap(true, hasChat = true, distancePx = 252, scrolling = false, tailUnchanged = false))
    }

    @Test fun backToLatestNeedsIntentAndDistance() {
        assertTrue(backToLatestVisible(60, followsLatest = false, thresholdPx = 48))
        assertFalse(backToLatestVisible(30, followsLatest = false, thresholdPx = 48))
        assertFalse(backToLatestVisible(60, followsLatest = true, thresholdPx = 48))
        assertFalse(backToLatestVisible(0, followsLatest = false, thresholdPx = 48))
    }

    @Test fun tableClipboardKeepsHeadersAndRowsOnly() {
        val text = tableClipboardText(
            listOf("分类", "支出", "占比"),
            listOf(listOf("餐饮", "¥75.00", "75%"), listOf("交通", "¥25.00", "25%")),
        )
        assertEquals(
            "分类 | 支出 | 占比\n餐饮 | ¥75.00 | 75%\n交通 | ¥25.00 | 25%",
            text,
        )
        assertFalse(text.contains("categories"))
        assertFalse(text.contains("\"blocks\""))
        assertFalse(text.contains("structured-table"))
    }
}
