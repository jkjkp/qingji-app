package cn.jkp.qingji.ui.feature

import cn.jkp.qingji.data.ledger.LedgerTotals
import cn.jkp.qingji.ui.feature.ledger.ledgerOverviewFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

class FeaturePresentersTest {
    @Test fun ledgerOverviewCalculatesSignedBalanceFromTotals() {
        val month = YearMonth.of(2026, 12)
        val loaded = ledgerOverviewFrom(month, LedgerTotals(expense = 248000L, income = 500000L, count = 12L), failed = false)
        assertFalse(loaded.loading)
        assertEquals(252000L, loaded.balanceFen)
        assertEquals(12L, loaded.count)

        val loading = ledgerOverviewFrom(month, null, failed = false)
        assertTrue(loading.loading)

        val failed = ledgerOverviewFrom(month, null, failed = true)
        assertTrue(failed.failed)
    }
}
