package cn.jkp.qingji.agent.transport

import java.net.HttpURLConnection
import java.net.URL
data class HttpResponse(val code: Int, val body: String)

/** 同步发一次 POST；网络异常以 IOException 抛出，HTTP 错误码由 [HttpResponse.code] 返回。 */
fun interface HttpPost {
    fun post(url: String, headers: Map<String, String>, body: String): HttpResponse
}

/**
 * 平台自带的 HttpURLConnection，零新增依赖。
 * 超时取需求口径：连接 15 s（首 token 无响应即判网络异常），读取 120 s（单次请求上限）。
 * 只接受 HTTPS，与「仅 https」的技术约束一致。
 * 正常读完并关闭响应流后不主动断开，让平台连接池复用 Keep-Alive；异常中断时才断开。
 */
class UrlConnectionHttpPost(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 120_000,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : HttpPost {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
        require(url.startsWith("https://")) { "only https endpoints are allowed" }
        val connection = open(URL(url))
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.doOutput = true
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return HttpResponse(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } catch (failure: Throwable) {
            connection.disconnect()
            throw failure
        }
    }
}
