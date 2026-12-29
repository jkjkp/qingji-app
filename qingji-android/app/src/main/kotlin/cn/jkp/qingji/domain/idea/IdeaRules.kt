package cn.jkp.qingji.domain.idea

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun validateContent(content: String) {
    require(content.trim().isNotEmpty()) { "想法内容不能为空" }
}

/** 标题选填，保存前去掉首尾空白；只有空白时视为未填写。 */
fun normalizeIdeaTitle(raw: String?): String? = raw?.trim()?.ifEmpty { null }

fun normalizeTagName(raw: String): String {
    val name = raw.trim()
    require(name.isNotEmpty()) { "标签名称不能为空" }
    return name
}

/** Ideas keep a minute-level local time; both date and time are required. */
fun occurredMillis(date: String, time: String, zone: ZoneId): Long {
    require(date.isNotBlank() && time.isNotBlank()) { "请选择发生日期和具体时间" }
    return LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
}

fun localDateTime(millis: Long, zone: ZoneId): LocalDateTime =
    Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()

private val minuteFormat = DateTimeFormatter.ofPattern("HH:mm")
private val dayFormat = DateTimeFormatter.ofPattern("M月d日")
private val fullDayFormat = DateTimeFormatter.ofPattern("yyyy年M月d日")

fun ideaTimeLabel(millis: Long, now: Long, zone: ZoneId): String {
    val value = localDateTime(millis, zone)
    val pattern = if (value.year == localDateTime(now, zone).year) dayFormat else fullDayFormat
    return "${value.format(pattern)} ${value.format(minuteFormat)}"
}
