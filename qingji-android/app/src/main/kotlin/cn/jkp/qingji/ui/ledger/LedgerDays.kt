package cn.jkp.qingji.ui.ledger

import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal class LedgerFrame(
    val entries: List<LedgerEntryEntity>,
    val days: List<Pair<LocalDate, List<LedgerEntryEntity>>>,
)

internal fun ledgerDays(entries: List<LedgerEntryEntity>, zone: ZoneId): List<Pair<LocalDate, List<LedgerEntryEntity>>> {
    val sections = LinkedHashMap<LocalDate, MutableList<LedgerEntryEntity>>()
    entries.forEach { entry ->
        val day = Instant.ofEpochMilli(entry.occurredTime).atZone(zone).toLocalDate()
        sections.getOrPut(day) { ArrayList() }.add(entry)
    }
    return sections.map { it.key to it.value }
}
