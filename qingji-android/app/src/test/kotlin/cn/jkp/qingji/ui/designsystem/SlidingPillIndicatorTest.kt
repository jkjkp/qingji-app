package cn.jkp.qingji.ui.designsystem

import cn.jkp.qingji.ui.designsystem.primitives.TabSlotBounds
import cn.jkp.qingji.ui.designsystem.primitives.interpolateTabSlot
import org.junit.Assert.assertEquals
import org.junit.Test

class SlidingPillIndicatorTest {
    @Test fun interpolatesPositionAndWidthContinuouslyAcrossSlots() {
        val slots = listOf(
            TabSlotBounds(left = 0f, width = 80f),
            TabSlotBounds(left = 84f, width = 100f),
            TabSlotBounds(left = 188f, width = 90f),
        )
        val atZero = interpolateTabSlot(slots, 0f)
        assertEquals(0f, atZero.left, 0.01f)
        assertEquals(80f, atZero.width, 0.01f)

        val mid = interpolateTabSlot(slots, 0.5f)
        assertEquals(42f, mid.left, 0.01f)
        assertEquals(90f, mid.width, 0.01f)

        val clampedHigh = interpolateTabSlot(slots, 5f)
        assertEquals(188f, clampedHigh.left, 0.01f)
        assertEquals(90f, clampedHigh.width, 0.01f)

        val clampedLow = interpolateTabSlot(slots, -1f)
        assertEquals(0f, clampedLow.left, 0.01f)
        assertEquals(80f, clampedLow.width, 0.01f)
    }
}
