package cn.jkp.qingji.domain.chat

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 会话历史的日期分组与时间文案；只依赖本机时区，规则集中在这里便于测试。 */
enum class HistoryGroup(val label: String) {
    TODAY("今天"),
    YESTERDAY("昨天"),
    THIS_WEEK("本周"),
    EARLIER("更早"),
}

fun historyGroup(time: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): HistoryGroup {
    val day = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        day == today -> HistoryGroup.TODAY
        day == today.minusDays(1) -> HistoryGroup.YESTERDAY
        day.isAfter(today.minusDays(7)) -> HistoryGroup.THIS_WEEK
        else -> HistoryGroup.EARLIER
    }
}

/** 今天显示时刻，昨天写“昨天”，一年内显示月日，跨年补年份；列表里不出现完整时间戳。 */
fun historyTimeLabel(time: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val moment = Instant.ofEpochMilli(time).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        moment.toLocalDate() == today -> moment.format(DateTimeFormatter.ofPattern("HH:mm"))
        moment.toLocalDate() == today.minusDays(1) -> "昨天"
        moment.year == today.year -> moment.format(DateTimeFormatter.ofPattern("M-d"))
        else -> moment.format(DateTimeFormatter.ofPattern("yyyy-M-d"))
    }
}
