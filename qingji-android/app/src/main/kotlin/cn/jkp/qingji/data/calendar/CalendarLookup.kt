package cn.jkp.qingji.data.calendar

import android.content.Context
import cn.jkp.qingji.domain.calendar.LunarCalendar
import cn.jkp.qingji.domain.calendar.LunarDay
import java.io.IOException
import java.net.URL
import java.time.LocalDate
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class CalendarResult(val day: LunarDay, val source: String)

/** 只缓存公开日期映射。错误响应不写缓存，闹钟与日历滚动不发起网络访问。 */
internal class CalendarLookup(
    context: Context? = null,
    private val fetch: suspend (LocalDate) -> String = ::fetchHko,
) {
    private val prefs = context?.applicationContext?.getSharedPreferences("hko_lunar_v1", Context.MODE_PRIVATE)
    private val memory = linkedMapOf<LocalDate, CalendarResult>()
    private val mutex = Mutex()

    suspend fun lookup(date: LocalDate): CalendarResult = withContext(Dispatchers.IO) {
        require(date in LunarCalendar.first..LunarCalendar.last) { LunarCalendar.RANGE_ERROR }
        mutex.withLock {
            memory[date]?.let { return@withLock it }
            val key = date.toString()
            val stored = prefs?.getString(key, null)
            val label = stored ?: try {
                val value = JSONObject(fetch(date)).getString("LunarDate")
                value.replace('閏', '闰').replace("十一月", "冬月").replace("十二月", "腊月")
                    .replace("臘月", "腊月").replace("一月", "正月")
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                null
            } catch (_: org.json.JSONException) {
                null
            } catch (_: SecurityException) {
                null
            }
            val local = requireNotNull(LunarCalendar.from(date))
            if (label != local.label) {
                if (label != null && label.matches(Regex("闰?[正二三四五六七八九十冬腊]月[初十廿二三][一二三四五六七八九十]"))) {
                    throw IllegalArgumentException("天文台与本地历表的日期不一致，请核对后再设置提醒。")
                }
                return@withLock CalendarResult(local, "本地历表")
            }
            if (stored == null && prefs != null) {
                val edit = prefs.edit()
                if (prefs.all.size >= 256) edit.clear()
                edit.putString(key, label).apply()
            }
            CalendarResult(local, "香港天文台").also {
                memory[date] = it
                if (memory.size > 128) memory.remove(memory.keys.first())
            }
        }
    }
}

private suspend fun fetchHko(day: LocalDate): String {
    val url = URL("https://data.weather.gov.hk/weatherAPI/opendata/lunardate.php?date=$day")
    val connection = url.openConnection() as HttpsURLConnection
    return try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 2000
        connection.readTimeout = 2500
        if (connection.responseCode != 200) throw IOException("农历接口暂不可用")
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
            val chars = CharArray(1024)
            var size = 0
            while (size < chars.size) {
                val n = input.read(chars, size, chars.size - size)
                if (n < 0) return@use String(chars, 0, size)
                size += n
            }
            throw IOException("农历响应过长")
        }
    } finally { connection.disconnect() }
}
