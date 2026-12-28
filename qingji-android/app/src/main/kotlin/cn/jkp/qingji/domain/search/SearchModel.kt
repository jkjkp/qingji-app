package cn.jkp.qingji.domain.search

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/** 全局搜索覆盖的三类记录。顺序决定 SQL UNION 的拼接顺序与类型条的显示顺序。 */
enum class SearchKind(val label: String) {
    TODO("待办"),
    LEDGER("账目"),
    IDEA("想法"),
}

/** 半开区间 [startMs, endMs)，由本地零点生成。 */
data class TimeWindow(val startMs: Long, val endMs: Long)

/**
 * 时间条件保留预设而不是绝对毫秒：跨天或进程重建后重新按当前时间换算，
 * 自定义范围才用具体日期。
 */
enum class TimePreset(val label: String) {
    TODAY("今天"),
    TOMORROW("明天"),
    YESTERDAY("昨天"),
    THIS_WEEK("本周"),
    NEXT_WEEK("下周"),
    LAST_WEEK("上周"),
    THIS_MONTH("本月"),
    LAST_MONTH("上月"),
    THIS_YEAR("今年"),
    CUSTOM("自定义范围"),
}

data class TimeFilter(
    val preset: TimePreset,
    val customStart: LocalDate? = null,
    val customEnd: LocalDate? = null,
) {
    /** 周一为一周起点；自定义范围两端都含。 */
    fun window(now: Long, zone: ZoneId): TimeWindow {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val (from, toExclusive) = when (preset) {
            TimePreset.TODAY -> today to today.plusDays(1)
            TimePreset.TOMORROW -> today.plusDays(1) to today.plusDays(2)
            TimePreset.YESTERDAY -> today.minusDays(1) to today
            TimePreset.THIS_WEEK -> monday to monday.plusWeeks(1)
            TimePreset.NEXT_WEEK -> monday.plusWeeks(1) to monday.plusWeeks(2)
            TimePreset.LAST_WEEK -> monday.minusWeeks(1) to monday
            TimePreset.THIS_MONTH -> today.withDayOfMonth(1) to today.withDayOfMonth(1).plusMonths(1)
            TimePreset.LAST_MONTH -> {
                val first = today.withDayOfMonth(1).minusMonths(1)
                first to first.plusMonths(1)
            }
            TimePreset.THIS_YEAR -> today.withDayOfYear(1) to today.withDayOfYear(1).plusYears(1)
            TimePreset.CUSTOM -> {
                val start = customStart ?: today
                val end = customEnd?.takeIf { !it.isBefore(start) } ?: start
                start to end.plusDays(1)
            }
        }
        return TimeWindow(
            from.atStartOfDay(zone).toInstant().toEpochMilli(),
            toExclusive.atStartOfDay(zone).toInstant().toEpochMilli(),
        )
    }

    /** 筛选按钮选中后直接显示取值，不再带「时间：」等前缀。 */
    fun valueLabel(): String = if (preset == TimePreset.CUSTOM) rangeLabel() else preset.label

    fun rangeLabel(): String {
        val start = customStart ?: return "自定义范围"
        val end = customEnd ?: start
        val pattern = if (start.year == end.year) "M/d" else "yy/M/d"
        val format = DateTimeFormatter.ofPattern(pattern)
        return "${start.format(format)}–${end.format(format)}"
    }
}

enum class TodoStatus(val label: String) {
    OPEN("未完成"),
    IN_PROGRESS("进行中"),
    DONE("已完成"),
    OVERDUE("已逾期"),
}

enum class LedgerFlow(val label: String) {
    EXPENSE("支出"),
    INCOME("收入"),
    REFUND("退款"),
}

/** 金额区间以分比较，两端都含且都取绝对值；空的一端不限制。 */
data class AmountRange(val minFen: Long? = null, val maxFen: Long? = null) {
    val isEmpty: Boolean get() = minFen == null && maxFen == null

    fun label(): String = when {
        minFen != null && maxFen != null -> "¥${yuan(minFen)}–¥${yuan(maxFen)}"
        minFen != null -> "≥¥${yuan(minFen)}"
        maxFen != null -> "≤¥${yuan(maxFen)}"
        else -> "金额"
    }

    private fun yuan(fen: Long): String = java.math.BigDecimal.valueOf(fen, 2).stripTrailingZeros().toPlainString()
}

/** 进入想法范围即启用。没有勾选标签时仍允许按标签名称检索。 */
data class IdeaTagFilter(val ids: Set<Long> = emptySet(), val untagged: Boolean = false) {
    init { require(!untagged || ids.isEmpty()) }
    val active get() = untagged || ids.isNotEmpty()
    fun toggle(id: Long) = IdeaTagFilter(if (id in ids) ids - id else ids + id)
}

data class SearchFilters(
    val time: TimeFilter? = null,
    val todoStatus: TodoStatus? = null,
    val flow: LedgerFlow? = null,
    val amount: AmountRange? = null,
    val ideaTags: IdeaTagFilter? = null,
    val noDeadline: Boolean = false,
) {
    init { require(!noDeadline || time == null) }

    val isEmpty: Boolean get() = time == null && !todoOnly && flow == null && amount == null && ideaTags?.active != true

    /** 待办状态只作用于待办；收支和金额只作用于账目。 */
    val todoOnly: Boolean get() = todoStatus != null || noDeadline
    val ledgerOnly: Boolean get() = flow != null || amount != null

    fun allowedKinds(): Set<SearchKind> = when {
        ideaTags != null -> setOf(SearchKind.IDEA)
        todoOnly -> setOf(SearchKind.TODO)
        ledgerOnly -> setOf(SearchKind.LEDGER)
        else -> SearchKind.entries.toSet()
    }
}

data class SearchQuery(
    val text: String = "",
    val kinds: Set<SearchKind> = emptySet(),
    val filters: SearchFilters = SearchFilters(),
    val matchIdeaTags: Boolean = false,
) {
    val hasKeyword: Boolean get() = text.isNotBlank()

    /** 分类只限定范围，不单独触发结果查询。 */
    val isEmpty: Boolean get() = !hasKeyword && filters.isEmpty
}

/** 金额两端允许空、允许零，非法输入抛出可展示的提示。 */
fun parseAmountBound(raw: String): Long? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    require(text.matches(Regex("[0-9]+(\\.[0-9]{1,2})?"))) { "金额须为数字，最多两位小数" }
    return java.math.BigDecimal(text).movePointRight(2).longValueExact().also {
        require(it <= Long.MAX_VALUE) { "金额过大" }
    }
}

/** 横轴用的“HH:mm”，与 task.due_time 的存储格式一致，可直接比较。 */
fun timeOfDay(now: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(now).atZone(zone).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))

fun localDateOf(millis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
