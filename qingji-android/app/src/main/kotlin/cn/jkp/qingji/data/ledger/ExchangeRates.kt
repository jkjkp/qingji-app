package cn.jkp.qingji.data.ledger

import cn.jkp.qingji.domain.ledger.ForeignMoney
import cn.jkp.qingji.domain.ledger.foreignCode
import cn.jkp.qingji.domain.ledger.rateValue
import cn.jkp.qingji.domain.time.TimeProvider
import java.io.IOException
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun localDay(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

internal data class RateQuote(
    val base: String, val day: LocalDate, val rate: String, val date: LocalDate, val fetched: Long,
) {
    fun convert(original: String) = ForeignMoney(base, original, "Frankfurter",
        rate = rate, requested = day, date = date, fetched = fetched)
}

internal class QuoteUnavailable(cause: Exception) :
    IllegalArgumentException("暂时查不到参考汇率，请重试或手动填写。",cause)

/** 只缓存报价。网络请求在会话事务之前完成，草稿校验和提交永不联网。 */
internal class ExchangeRates(
    private val clock: TimeProvider,
    private val fetch: suspend (String, LocalDate?) -> String = ::frankfurter,
) {
    private val lock = Mutex()
    private val cache = linkedMapOf<Pair<String,LocalDate>, RateQuote>()
    fun today() = localDay(clock.nowMillis())

    fun cached(code: String, day: LocalDate): RateQuote? = synchronized(cache) {
        cache[code to day]?.takeIf {
            clock.nowMillis() - it.fetched in 0 until
                (if (day == today() || it.date != day) 3_600_000L else 30L * 86_400_000)
        }
    }

    suspend fun lookup(currency: String, day: LocalDate = today()): RateQuote = lock.withLock {
        val base = foreignCode(currency)
        require(day <= today()) { "不能查询未来汇率，请核对发生日期。" }
        cached(base,day)?.let { return@withLock it }
        val quote = try {
            val raw = fetch(base,day.takeUnless { it == today() })
            // 保留响应中的十进制字面值，不让 Android JSONObject 将汇率转换为 Double。
            val literal = Regex(""""rate"\s*:\s*(\d+(?:\.\d+)?)\s*(?=[,}])""").findAll(raw).single()
            val rate = literal.groupValues[1]
            val json = JSONObject(raw.replaceRange(literal.groups[1]!!.range, "\"$rate\""))
            require(json.getString("base") == base && json.getString("quote") == "CNY" && json.get("rate") == rate)
            rateValue(rate)
            val date = LocalDate.parse(json.getString("date"))
            require(date in day.minusDays(7)..day)
            RateQuote(base, day, rate, date, clock.nowMillis())
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw QuoteUnavailable(e)
        }
        synchronized(cache) {
            cache[base to day] = quote
            if (cache.size > 64) cache.remove(cache.keys.first())
        }
        quote
    }
}

private suspend fun frankfurter(base: String, date: LocalDate?): String = withContext(Dispatchers.IO) {
    val path = "https://api.frankfurter.dev/v2/rate/$base/CNY" + (date?.let { "?date=$it" } ?: "")
    val connection = URL(path).openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 4000
        connection.readTimeout = 5000
        if (connection.responseCode != 200) throw IOException("汇率服务暂不可用")
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(1024)
            buildString {
                while (true) {
                    val size = reader.read(buffer)
                    if (size < 0) break
                    require(length + size <= 4096)
                    append(buffer, 0, size)
                }
            }
        }
    } finally { connection.disconnect() }
}
