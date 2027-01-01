package cn.jkp.qingji.agent.tools

import cn.jkp.qingji.data.calendar.CalendarLookup
import cn.jkp.qingji.domain.calendar.LeapPolicy
import cn.jkp.qingji.domain.calendar.LunarCalendar
import cn.jkp.qingji.domain.calendar.LunarPattern
import cn.jkp.qingji.domain.task.PeriodKind
import cn.jkp.qingji.domain.task.RepeatRule
import cn.jkp.qingji.domain.time.SystemTimeProvider
import cn.jkp.qingji.domain.time.TimeProvider
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** 读工具仅给出预览。只有已有待办写工具能提交生成的规则。 */
internal class LunarTool(
    private val lookup: CalendarLookup,
    private val clock: TimeProvider = SystemTimeProvider,
) : ReadTool("lunar_calendar",
    "农历必查，勿心算。date=公历YYYY-MM-DD查农历。反查传month、days(日号逗分，0月末)，year=指定农历年，否则从date或今天起找下次。" +
        "repeat=year或month(月重复month=0)，times=HH:mm逗分，end=公历结束日。leap=REGULAR普通/BOTH含闰/LEAP仅闰/PREFER_LEAP闰优先，闰月生日策略不明先问。小月默认跳过，clamp=true按月末。除夕用12月0日闰优先。只读，创建重复须原样使用返回的repeatRule。",
    listOf("date","year","month","days","repeat","times","leap","clamp","end")
) {
    override suspend fun execute(args: JSONObject): JSONObject = try {
        validate(args)
        require(!args.has(HANDLE))
        val date = if (args.has("date")) parseDate(args.getString("date"))
            else epochDate(clock.nowMillis(), ZoneId.systemDefault())
        require(date in LunarCalendar.first..LunarCalendar.last) { LunarCalendar.RANGE_ERROR }
        if (!args.has("month")) {
            require(args.keys().asSequence().all { it == "date" })
            val result = lookup.lookup(date)
            value(date, result.source)
        } else resolve(args, date)
    } catch (e: IllegalArgumentException) {
        JSONObject().put("code","invalid_lunar").put("error", e.message?.takeIf { msg -> msg.any { it in '一'..'龥' } } ?: "请核对农历月份、日期和重复规则")
    } catch (_: DateTimeException) {
        JSONObject().put("code","invalid_lunar").put("error", "请核对日期和时刻")
    }

    private fun resolve(args: JSONObject, date: LocalDate): JSONObject {
        val month = args.getString("month").toInt()
        val days = args.optString("days").split(',').map(String::toInt).toSet()
        val every = args.optString("repeat")
        require(every in listOf("", "month", "year") && (month != 0 || every != "year"))
        require(every != "month" || month == 0)
        val leap = LeapPolicy.valueOf(args.optString("leap", if (month == 0) "BOTH" else "REGULAR"))
        require(args.optString("clamp", "false") in setOf("true","false"))
        val pattern = LunarPattern(month, leap, args.optString("clamp") == "true")
        val times = args.optString("times").takeIf { it.isNotBlank() }?.split(',')?.map(LocalTime::parse)?.toSet().orEmpty()
        val end = args.optString("end").takeIf { it.isNotBlank() }?.let(::parseDate)
        require(every.isNotEmpty() || times.isEmpty() && end == null)
        val year = if (args.has("year")) args.getString("year").toInt() else null
        require(year == null || !args.has("date") && month != 0 && every.isEmpty()) { "指定农历年用于单次反查，重复请传公历起始日" }
        if (year != null) {
            require(days.size == 1 && leap != LeapPolicy.BOTH && !pattern.clamp)
            val isLeap = leap == LeapPolicy.LEAP || leap == LeapPolicy.PREFER_LEAP &&
                LunarCalendar.year(year).any { it.month == month && it.leap }
            val day = days.single()
            val length = LunarCalendar.year(year).find { it.month == month && it.leap == isLeap }?.length
            return value(LunarCalendar.toDate(year, month, if (day == 0) length ?: 0 else day, isLeap))
        }
        val rule = RepeatRule(if (pattern.monthly) PeriodKind.MONTHLY else PeriodKind.YEARLY,
            date, days, times, end, lunar = pattern)
        val next = pattern.dates(date, end, days).take(3).toList()
        require(next.isNotEmpty()) { "当前日期范围内没有符合条件的农历日期" }
        return value(next.first()).apply {
            if (every.isNotEmpty()) {
                put("repeatRule", rule.copy(anchor = next.first()).encode())
                put("description", rule.label)
                put("next", JSONArray(next.map { it.toString() }))
            }
        }
    }

    private fun value(date: LocalDate, source: String = "本地历表"): JSONObject {
        val lunar = requireNotNull(LunarCalendar.from(date))
        return JSONObject().put("date", date.toString()).put("lunarYear", lunar.month.year)
            .put("lunar", lunar.label).put("festival", lunar.festival).put("source", source)
    }
}
