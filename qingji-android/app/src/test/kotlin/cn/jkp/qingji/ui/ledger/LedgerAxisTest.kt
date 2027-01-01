package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.ui.components.chartTicks

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

class LedgerAxisTest {
    @Test fun positiveValuesRiseFromZeroEvenForOneCent() {
        for (peak in listOf(1L, 7L, 18520L, Long.MAX_VALUE)) {
            val ticks = chartTicks(listOf(peak))
            assertEquals(BigDecimal.ZERO, ticks.first())
            assertTrue(ticks.last() >= peak.toBigDecimal())
            assertTrue(ticks.zipWithNext().all { it.first < it.second })
        }
    }

    @Test fun netAxisCoversBothDirectionsAndAlwaysShowsZero() {
        for (values in listOf(listOf(-1L, -2L), listOf(-800L, 77L), listOf(0L))) {
            val ticks = chartTicks(values)
            assertTrue(BigDecimal.ZERO in ticks)
            assertTrue(ticks.first() <= values.min().toBigDecimal())
            assertTrue(ticks.last() >= values.max().toBigDecimal())
        }
    }
}
