package cn.jkp.qingji.data.ledger

import cn.jkp.qingji.domain.ledger.StatsPeriod
import cn.jkp.qingji.domain.ledger.TrendBucket
import cn.jkp.qingji.domain.ledger.TrendGrain
import cn.jkp.qingji.domain.ledger.TrendMetric
import cn.jkp.qingji.domain.ledger.TrendSample
import cn.jkp.qingji.domain.ledger.averageFen
import cn.jkp.qingji.domain.ledger.spendingChange
import cn.jkp.qingji.domain.ledger.trendSeries
import cn.jkp.qingji.domain.ledger.weekdays
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class LedgerStatsSnapshot(
    val entries: List<LedgerEntryEntity>,
    val total: LedgerTotals,
    val previous: LedgerTotals,
    val gross: List<CategoryAmount>,
    val afterRefunds: List<CategoryAmount>,
)

internal data class DatedBill(val entry: LedgerEntryEntity, val date: LocalDate) {
    val expense get() = entry.entryType == "expense"
}

internal enum class BillSlice { PERIOD, CATEGORY, AFTER_REFUNDS, WEEKDAY, LARGEST }

internal class LedgerStatistics(
    val snapshot: LedgerStatsSnapshot,
    val period: StatsPeriod,
    zone: ZoneId,
    grains: List<TrendGrain>,
) {
    val total = snapshot.total
    val dailyAverage = averageFen(total.expense, period.days)
    val change = spendingChange(total.expense, snapshot.previous.expense, period.days)
    val bills = snapshot.entries.map { DatedBill(it, Instant.ofEpochMilli(it.occurredTime).atZone(zone).toLocalDate()) }
    val largest = bills.filter { it.expense }.sortedByDescending { it.entry.amountFen }
    private val daily = largest.groupingBy { it.date }.fold(0L) { sum, bill -> sum + bill.entry.amountFen }
    val peakDay = daily.maxByOrNull { it.value }?.toPair()
    val weekdays = period.weekdays(daily)
    val series = run {
        val samples = bills.map { TrendSample(it.entry.occurredTime, !it.expense, it.entry.amountFen) }
        grains.associateWith { trendSeries(samples, period, it, zone) }
    }

    fun details(slice: BillSlice, id: Long, bucket: TrendBucket, metric: TrendMetric): List<DatedBill> =
        when (slice) {
            BillSlice.LARGEST -> largest
            BillSlice.WEEKDAY -> bills.filter { it.expense && it.date.dayOfWeek.value.toLong() == id }
            BillSlice.CATEGORY, BillSlice.AFTER_REFUNDS -> bills.filter {
                it.entry.categoryId == id && (it.expense || slice == BillSlice.AFTER_REFUNDS && it.entry.isRefund)
            }
            BillSlice.PERIOD -> bills.filter {
                it.date in bucket.start..bucket.end && when (metric) {
                    TrendMetric.EXPENSE -> it.expense
                    TrendMetric.INCOME -> !it.expense
                    else -> true
                }
            }
        }
}
