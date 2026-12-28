package cn.jkp.qingji.agent.transport

import cn.jkp.qingji.agent.transport.ProbeOutcome.Code
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

class ChatCompletionsClient(
    private val firstMs: Long = 15_000,
    private val totalMs: Long = 120_000,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpsURLConnection },
) {
    private sealed interface Event {
        data object First : Event
        data class Text(val value: String) : Event
        data class End(val result: Completion) : Event
    }

    suspend fun stream(
        endpoint: LlmEndpoint,
        apiKey: String,
        messages: JSONArray,
        tools: JSONArray = JSONArray(),
        onText: (String) -> Unit = {},
    ): Completion {
        guardEndpoint(endpoint, apiKey)?.let { return Completion.Failure(it.code, it.message) }
        val connection = try {
            open(URL(completionUrl(endpoint)))
        } catch (_: java.net.MalformedURLException) {
            return Completion.Failure(Code.BAD_ENDPOINT, "接口地址不合法")
        } catch (_: IOException) {
            return networkError()
        }
        val body = JSONObject().put("model", endpoint.model).put("stream", true).put("messages", messages)
        if (tools.length() > 0) body.put("tools", tools)
        if (endpoint.disableThinking) body.put("thinking", JSONObject().put("type", "disabled"))

        // 阻塞式平台 IO 不保证立即响应取消。调用方独立计时，关闭通道后不再投递迟到的内容。
        val events = Channel<Event>(16)
        val payload = body.toString().toByteArray()
        // 只有完整收到 [DONE] 并关闭响应流后才保留连接供下一轮复用；超时、取消或流异常时强制断开。
        val reusable = AtomicBoolean(false)
        var keepAlive = false
        try {
            return withTimeoutOrNull(totalMs) {
                Dispatchers.IO.asExecutor().execute {
                    try {
                        val result = exchange(connection, apiKey, payload, reusable) {
                            if (events.trySendBlocking(it).isFailure) throw IOException()
                        }
                        events.trySendBlocking(Event.End(result))
                    } catch (failure: Exception) {
                        events.close(failure)
                    }
                }
                var event = withTimeoutOrNull(firstMs) { events.receive() }
                    ?: return@withTimeoutOrNull Completion.Failure(Code.TIMEOUT, "网络异常，等待首个响应超时")
                while (event !is Event.End) {
                    if (event is Event.Text) onText(event.value)
                    event = events.receive()
                }
                keepAlive = reusable.get()
                event.result
            } ?: Completion.Failure(Code.TIMEOUT, "请求总时长超限，请重试")
        } finally {
            events.cancel()
            if (!keepAlive) Dispatchers.IO.asExecutor().execute { connection.disconnect() }
        }
    }

    private fun exchange(
        connection: HttpURLConnection,
        key: String,
        payload: ByteArray,
        reusable: AtomicBoolean,
        send: (Event) -> Unit,
    ): Completion = try {
        with(connection) {
            instanceFollowRedirects = false
            connectTimeout = firstMs.toInt()
            readTimeout = totalMs.toInt()
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("Authorization", "Bearer $key")
            outputStream.use { it.write(payload) }
            val status = responseCode
            if (status !in 200..299) return httpError(status)
            val delta = CompletionDelta()
            var waiting = true
            inputStream.use { input ->
                input.readEvents { frame ->
                    delta.append(frame, {
                        if (waiting) send(Event.First)
                        waiting = false
                    }, { send(Event.Text(it)) })
                }
            }
            val result = delta.finish()
            reusable.set(true)
            result
        }
    } catch (_: SocketTimeoutException) {
        Completion.Failure(Code.TIMEOUT, "连接超时，检查网络")
    } catch (_: IOException) {
        networkError()
    } catch (_: JSONException) {
        invalid()
    } catch (_: InvalidStream) {
        invalid()
    } catch (_: IllegalArgumentException) {
        Completion.Failure(Code.BAD_ENDPOINT, "接口地址或请求参数不合法")
    }

    private fun networkError() = Completion.Failure(Code.NETWORK, "网络不可用或连接中断")
    private fun invalid() = Completion.Failure(Code.BAD_RESPONSE, "流式响应不完整或格式错误")

    private fun httpError(status: Int) = when (status) {
        401, 403 -> Completion.Failure(Code.UNAUTHORIZED, "密钥无效或无权限（$status）")
        404 -> Completion.Failure(Code.NOT_FOUND, "地址或模型名不存在（404）")
        429 -> Completion.Failure(Code.RATE_LIMIT, "请求过于频繁（429）")
        in 500..599 -> Completion.Failure(Code.SERVER, "服务端错误（$status）")
        else -> Completion.Failure(Code.REJECTED, "请求被拒绝（$status）")
    }
}
