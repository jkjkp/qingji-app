package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class LedgerDaysTest {
    @Test fun midnightDependsOnZoneAndKeepsStableEntryOrder() {
        val midnight = Instant.parse("2026-12-17T16:00:00Z").toEpochMilli()
        fun entry(id: Long, at: Long) = LedgerEntryEntity(id = id, entryType = "expense", amountFen = 100,
            categoryId = 1, occurredTime = at, createTime = at, updateTime = at)
        val entries = listOf(entry(3, midnight), entry(2, midnight), entry(1, midnight - 1))
        val days = ledgerDays(entries, ZoneId.of("Asia/Shanghai"))
        assertEquals(listOf(LocalDate.parse("2026-12-18"), LocalDate.parse("2026-12-17")), days.map { it.first })
        assertEquals(entries.take(2), days.first().second)
        assertEquals(entries, ledgerDays(entries, ZoneId.of("UTC")).single().second)
        assertEquals(0, ledgerDays(emptyList(), ZoneId.of("UTC")).size)
    }
}
