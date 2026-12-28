package cn.jkp.qingji.domain.interaction

import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 使用固定发送时间。这里只给已定位的待办补字段，不假定网络和模型能力。 */
class V2TimeSemanticsTest {
    private val now = LocalDateTime.parse("2026-12-26T14:00")
    private val today = "2026-12-26"
    private val tomorrow = "2026-12-27"
    private val later = "2026-12-28"
    private val pm = JSONObject("""{"startDate":"2026-12-27","startTime":"15:00","note":"待保留"}""")
    private val both = JSONObject("""{"startDate":"2026-12-27","startTime":"15:00","dueDate":"2026-12-27","dueTime":"19:00"}""")
    private val due = JSONObject("""{"dueDate":"2026-12-27","dueTime":"09:15","dueReminder":false}""")

    private fun fields(text: String, old: JSONObject = JSONObject(), hint: String? = null,
        sent: LocalDateTime = now): Map<String, String> {
        val original = old.toString()
        val parsed = requireNotNull(draftPatch("task", old, text, sent, hint)) { text }
        assertNull(text, parsed.question)
        assertEquals("解析不得提前改草稿", original, old.toString())
        assertFalse(text, "note" in parsed.fields || "title" in parsed.fields)
        return parsed.fields
    }

    private fun range(text: String, start: String, end: String, from: String = tomorrow, to: String = from,
        old: JSONObject = JSONObject(), sent: LocalDateTime = now) {
        val patch = fields(text, old, sent = sent)
        assertEquals(text, listOf(from, start, to, end),
            listOf("startDate", "startTime", "dueDate", "dueTime").map { patch[it] })
    }

    private fun one(text: String, at: String, date: String = tomorrow, role: String = "due",
        old: JSONObject = JSONObject(), hint: String? = null) {
        val patch = fields(text, old, hint)
        val other = if (role == "due") "start" else "due"
        assertEquals(text, date, patch[role + "Date"])
        assertEquals(text, at, patch[role + "Time"])
        assertFalse("不得改动另一端", patch.keys.any { it.startsWith(other) })
    }

    private fun clarify(text: String, old: JSONObject = JSONObject()) {
        val patch = requireNotNull(draftPatch("task", old, text, now)) { text }
        assertFalse(text, patch.question.isNullOrBlank())
        assertTrue("澄清时不可提前更新单端", patch.fields.isEmpty())
        assertFalse(patch.question.orEmpty().contains("请只指定一个时间"))
    }

    @Test fun C001_spokenInterval() = range("明天下午三点到七点", "15:00", "19:00")
    @Test fun C002_timeRolesFromPreviousDraft() = range("开始时间是3点，截止到7点", "15:00", "19:00", old = pm)
    @Test fun C003_24hourClock() = range("明天15:00到19:00", "15:00", "19:00")
    @Test fun C004_twoPeriods() = range("明天上午九点到下午两点", "09:00", "14:00")
    @Test fun C005_halfPast() = range("明天下午三点半至五点半", "15:30", "17:30")
    @Test fun C006_minutesAndWhitespace() = range("明天 09:05 - 11:45", "09:05", "11:45")
    @Test fun C007_explicitLabels() = range("明天开始时间09:30，截止时间12:00", "09:30", "12:00")
    @Test fun C008_fullWidthClock() = range("明天 08：20 至 09：40", "08:20", "09:40")
    @Test fun C009_enDash() = range("明天10:00–11:00", "10:00", "11:00")
    @Test fun C010_periodShorthand() = range("明晚七点到九点", "19:00", "21:00")
    @Test fun C011_todayFuture() = range("今天15点到18点", "15:00", "18:00", today)
    @Test fun C012_dayAfterTomorrow() = range("后天上午8点至10点", "08:00", "10:00", later)
    @Test fun C013_writtenDate() = range("2026-12-28 13:10到15:20", "13:10", "15:20", later)
    @Test fun C014_prefixAndEndLabel() = range("改为明天下午2点开始，晚上7点结束", "14:00", "19:00")
    @Test fun C015_noonToAfternoon() = range("明天中午12点到下午两点", "12:00", "14:00")
    @Test fun C016_spokenMinutes() = range("明天上午9点05分到11点50分", "09:05", "11:50")
    @Test fun C017_minuteBoundary() = range("明天15:59到16:00", "15:59", "16:00")
    @Test fun C018_quarterToThreeQuarters() = range("明早八点一刻到九点三刻", "08:15", "09:45")
    @Test fun C019_replacementUsesDraftDate() = range("改到16:00至20:00", "16:00", "20:00", old = both)
    @Test fun C020_newDayOverridesDraft() = range("后天早上六点到八点", "06:00", "08:00", later, old = both)

    @Test fun C021_24hourPoint() = one("明天16:20", "16:20")
    @Test fun C022_midnight() = one("明天凌晨十二点", "00:00")
    @Test fun C023_noon() = one("明天中午12点", "12:00")
    @Test fun C024_quarter() = one("明晚八点一刻", "20:15")
    @Test fun C025_ambiguousPoint() = clarify("明天九点")
    @Test fun C026_illegalHour() = clarify("明天25点")
    @Test fun C027_invalidCalendarDate() = clarify("2027-02-29 17:00")
    @Test fun C028_pastExplicitTime() = clarify("今天上午九点")
    @Test fun C029_relativeHours() = one("两小时后", "16:00", today)
    @Test fun C030_relativeMinutes() = one("45分钟后", "14:45", today)

    @Test fun C031_nightToMorning() = range("今晚十一点到明早一点", "23:00", "01:00", today, tomorrow)
    @Test fun C032_differentDates() = range("明天22:00到后天02:30", "22:00", "02:30", tomorrow, later)
    @Test fun C033_nextDayKeyword() = range("明晚十点到次日凌晨三点", "22:00", "03:00", tomorrow, later)
    @Test fun C034_utcYearBoundary() = range("2026-12-31 23:30至2027-01-01 00:30",
        "23:30", "00:30", "2026-12-31", "2027-01-01")
    @Test fun C035_twoFullDays() {
        val patch = fields("明天开始，后天截止")
        assertEquals(tomorrow, patch["startDate"])
        assertEquals(later, patch["dueDate"])
        assertFalse(patch.keys.any { it.endsWith("Time") })
    }
    @Test fun C036_crossMonthRelative() = range("今天23:00到明天02:00", "23:00", "02:00",
        "2027-04-30", "2027-05-01", sent = LocalDateTime.parse("2027-04-30T11:20"))
    @Test fun C037_leapDay() = range("明天07:00到后天08:00", "07:00", "08:00",
        "2028-02-29", "2028-03-01", sent = LocalDateTime.parse("2028-02-28T14:00"))
    @Test fun C038_secondEndpointAtMidnight() = range("今天18:00到明天00:00", "18:00", "00:00", today, tomorrow)
    @Test fun C039_invertedRangeRequiresContext() = clarify("明天22:00到02:00")
    @Test fun C040_invalidEndNoPartialWrite() = clarify("明天09:30到后天15:60", both)

    @Test fun C041_notBefore() = one("明天下午三点后", "15:00", role = "start")
    @Test fun C042_onlyAvailableAfter() = one("明天16:00以后", "16:00", role = "start")
    @Test fun C043_earliest() = one("明天最早下午四点", "16:00", role = "start")
    @Test fun C044_notLaterThan() = one("明天下午五点前", "17:00")
    @Test fun C045_latest() = one("明天最晚18:00", "18:00")
    @Test fun C046_explicitStartOnly() = one("开始时间改为16点", "16:00", role = "start", old = both)
    @Test fun C047_explicitDueAddsNewEndpoint() = one("截止时间改到19:30", "19:30", old = pm)
    @Test fun C048_afterInferredPeriod() = one("三点以后", "15:00", role = "start", hint = "$tomorrow 下午")
    @Test fun C049_beforeBound() = one("明天上午十点之前", "10:00")
    @Test fun C050_newErrandIsNotAnEdit() {
        assertNull(draftPatch("task", both, "明天去yonex取拍子，下午三点穿好，三点后再去", now))
    }

    @Test fun C051_negation() = one("不是三点，是五点", "17:00", role = "start", old = pm)
    @Test fun C052_correctionOfDue() = one("不是上午9点，是上午10点", "10:00", old = due)
    @Test fun C053_twoCandidateRoles() = clarify("不是3点，是5点", both)
    @Test fun C054_changeBothOverridesPeriod() = range("开始改到上午九点，截止改到下午五点",
        "09:00", "17:00", old = both)
    @Test fun C055_repeatedClockIsOneBound() = one("明天下午3点，3点以后", "15:00", role = "start")
    @Test fun C056_invalidStartNoPartialWrite() = clarify("明天25:00到后天01:00", both)
    @Test fun C057_distinctErrandsNotMerged() {
        assertNull(draftPatch("task", both, "明天三点买菜，五点去接人", now))
    }
    @Test fun C058_questionIsNotCorrection() {
        assertNull(draftPatch("task", pm, "为什么是下午三点半？", now))
    }
    @Test fun C059_multipleChoices() = clarify("明天15:00还是16:00", pm)
    @Test fun C060_titleWithClocksIsLiteral() {
        val patch = draftPatch("task", both, "标题改为3点到7点", now)
        assertEquals(mapOf("title" to "3点到7点"), patch?.fields)
    }

    @Test fun C061_morningHint() = one("九点半", "09:30", hint = "$tomorrow 早上")
    @Test fun C062_eveningHint() = one("九点半", "21:30", hint = "$tomorrow 晚上")
    @Test fun C063_oldTimeSuppliesPeriod() = one("改为四点", "16:00", role = "start", old = pm)
    @Test fun C064_explicitOverridesHint() = one("明天上午九点", "09:00", hint = "$tomorrow 晚上")
    @Test fun C065_explicit24hOverridesPeriod() = one("08:50", "08:50", role = "start", old = pm)
    @Test fun C066_replacePeriodKeepMinutes() = one("改成晚上", "21:15", old = due)
    @Test fun C067_noMinuteInvented() = clarify("明天下午")
    @Test fun C068_keepDisabledReminder() {
        val patch = fields("改到十点半", due)
        assertEquals("10:30", patch["dueTime"])
        assertTrue("dueReminder" !in patch)
    }
    @Test fun C069_relativeToDraft() = one("提前半小时", "08:45", old = due)
    @Test fun C070_emptyPeriodNoDate() {
        val hint = initialPeriod("晚上回宿舍带肥皂", now)
        assertEquals("$today 晚上", hint)
        val draft = JSONObject().put("title", "带肥皂")
        normalizeNewTask("晚上回宿舍带肥皂", draft, now)
        assertTrue(draft.optString("dueDate").isBlank())
        assertTrue(draft.optString("dueTime").isBlank())
    }
}
