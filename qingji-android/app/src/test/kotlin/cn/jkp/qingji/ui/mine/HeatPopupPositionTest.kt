package cn.jkp.qingji.ui.mine

import androidx.compose.ui.unit.*
import org.junit.Assert.*
import org.junit.Test

class HeatPopupPositionTest {
    @Test fun middleBandKeepsThePreviousSide() {
        assertTrue(showOnRight(.48f, null))
        assertFalse(showOnRight(.52f, null))
        assertTrue(showOnRight(.60f, true))
        assertFalse(showOnRight(.61f, true))
        assertFalse(showOnRight(.40f, false))
        assertTrue(showOnRight(.39f, false))
    }

    @Test fun cornersRespectInsetsAndStayAcrossFromTouch() {
        for (x in listOf(20, 340)) for (y in listOf(40, 600)) {
            val p = position(x, y)
            assertEquals(if (x == 20) 44 else 216, p.x)
            assertEquals(if (y == 40) 32 else 492, p.y)
        }
    }

    @Test fun largeTextNearTopCanFlipBelow() {
        assertEquals(IntOffset(92, 88), position(180, 40, 260))
    }

    private fun position(x: Int, y: Int, width: Int = 100) =
        HeatPopupPosition(IntOffset(x, y), x <= 180, IntRect(8, 32, 8, 28), 24)
            .calculatePosition(IntRect.Zero, IntSize(360, 640), LayoutDirection.Ltr, IntSize(width, 60))
}
