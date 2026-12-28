package cn.jkp.qingji.agent.transport

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException

/** 一次探测要用的端点快照：模型名、厂商地址与是否关闭思考模式。 */
data class LlmEndpoint(
    val model: String,
    val baseUrl: String,
    val disableThinking: Boolean = false,
)

/** 厂商级连通结果：只看地址、密钥与模型名是否可用。 */
sealed interface ProbeOutcome {
    data object Connected : ProbeOutcome
    data class Failed(val code: String, val message: String) : ProbeOutcome

    object Code {
        const val MISSING_KEY = "missing_key"
        const val BAD_ENDPOINT = "bad_endpoint"
        const val UNAUTHORIZED = "unauthorized"
        const val NOT_FOUND = "not_found"
        const val RATE_LIMIT = "rate_limited"
        const val SERVER = "server_error"
        const val REJECTED = "rejected"
        const val TIMEOUT = "timeout"
        const val NETWORK = "network"
        const val BAD_RESPONSE = "bad_response"
    }
}

/** 模型级工具调用结果：`Unsupported` 只说明这个模型不支持，不代表连接失败。 */
sealed interface ToolProbe {
    data object Supported : ToolProbe
    data object Unsupported : ToolProbe
    data class Failed(val code: String, val message: String) : ToolProbe
}

/**
 * 两级探测（见 Agent 设计需求 4.10）：先验证厂商连通，再用同一模型探测工具调用。
 * 两次都非流式、只读，不写会话与业务数据。
 * 带工具那次若被服务端整体拒绝（例如中转网关不认 `tools`），按不支持工具处理而不是报错，
 * 因为 M12 本来就要为这种情况准备单次归纳的降级路径。
 */
class ChatCompletionsProbe(private val post: HttpPost = UrlConnectionHttpPost()) {
    fun connect(endpoint: LlmEndpoint, apiKey: String): ProbeOutcome {
        guardEndpoint(endpoint, apiKey)?.let { return it }
        return when (val step = send(completionUrl(endpoint), apiKey, requestBody(endpoint, withTool = false))) {
            is Step.Failed -> step.outcome
            is Step.Ok -> ProbeOutcome.Connected
        }
    }

    fun probeTools(endpoint: LlmEndpoint, apiKey: String): ToolProbe {
        guardEndpoint(endpoint, apiKey)?.let { return ToolProbe.Failed(it.code, it.message) }
        return when (val step = send(completionUrl(endpoint), apiKey, requestBody(endpoint, withTool = true))) {
            is Step.Ok -> if (hasToolCall(step.body)) ToolProbe.Supported else ToolProbe.Unsupported
            is Step.Failed ->
                if (step.outcome.code == ProbeOutcome.Code.REJECTED) ToolProbe.Unsupported
                else ToolProbe.Failed(step.outcome.code, step.outcome.message)
        }
    }

    private sealed interface Step {
        data class Ok(val body: String) : Step
        data class Failed(val outcome: ProbeOutcome.Failed) : Step
    }

    private fun send(url: String, apiKey: String, body: String): Step = try {
        val response = post.post(
            url,
            mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $apiKey"),
            body,
        )
        when {
            response.code in 200..299 ->
                if (hasChoice(response.body)) Step.Ok(response.body)
                else Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.BAD_RESPONSE, "返回内容无法解析：${snippet(response.body)}"))
            response.code == 401 || response.code == 403 ->
                Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.UNAUTHORIZED, "密钥无效或无权限（${response.code}）"))
            response.code == 404 ->
                Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.NOT_FOUND, "地址或模型名不存在（404）"))
            response.code == 429 ->
                Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.RATE_LIMIT, "请求过于频繁（429）"))
            response.code in 500..599 ->
                Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.SERVER, "服务端错误（${response.code}）"))
            else ->
                Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.REJECTED, "请求被拒绝（${response.code}）：${snippet(response.body)}"))
        }
    } catch (_: SocketTimeoutException) {
        Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.TIMEOUT, "连接超时，检查网络"))
    } catch (_: IOException) {
        Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.NETWORK, "网络不可用"))
    } catch (_: IllegalArgumentException) {
        Step.Failed(ProbeOutcome.Failed(ProbeOutcome.Code.BAD_ENDPOINT, "接口地址不合法"))
    }
}

/** 请求体：`thinking` 关闭是 DeepSeek 的口径，强制调用工具在思考模式下会被拒绝。 */
internal fun requestBody(endpoint: LlmEndpoint, withTool: Boolean): String {
    val body = JSONObject()
        .put("model", endpoint.model)
        .put("stream", false)
        .put("max_tokens", if (withTool) 64 else 8)
        .put(
            "messages",
            JSONArray().put(
                JSONObject().put("role", "user")
                    .put("content", if (withTool) "调用 qingji_probe 工具，参数 ping 填 ok。" else "ping"),
            ),
        )
    if (endpoint.disableThinking) body.put("thinking", JSONObject().put("type", "disabled"))
    if (withTool) {
        body.put(
            "tools",
            JSONArray().put(
                JSONObject().put("type", "function").put(
                    "function",
                    JSONObject()
                        .put("name", "qingji_probe")
                        .put("description", "连接测试用的空工具，只回显 ping")
                        .put(
                            "parameters",
                            JSONObject().put("type", "object")
                                .put("properties", JSONObject().put("ping", JSONObject().put("type", "string")))
                                .put("required", JSONArray().put("ping")),
                        ),
                ),
            ),
        )
        // 强制调用比 auto 可靠：auto 下模型可能只回文本，会被误判为不支持工具。
        body.put(
            "tool_choice",
            JSONObject().put("type", "function").put("function", JSONObject().put("name", "qingji_probe")),
        )
    }
    return body.toString()
}

internal fun hasChoice(body: String): Boolean = try {
    JSONObject(body).optJSONArray("choices")?.length() ?: 0 > 0
} catch (_: Exception) {
    false
}

internal fun hasToolCall(body: String): Boolean = try {
    JSONObject(body).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        ?.optJSONArray("tool_calls")?.length() ?: 0 > 0
} catch (_: Exception) {
    false
}

private fun snippet(body: String) = body.take(160).replace('\n', ' ')

internal fun completionUrl(endpoint: LlmEndpoint) = endpoint.baseUrl.trimEnd('/') + "/chat/completions"

internal fun guardEndpoint(endpoint: LlmEndpoint, apiKey: String): ProbeOutcome.Failed? = when {
    apiKey.isBlank() -> ProbeOutcome.Failed(ProbeOutcome.Code.MISSING_KEY, "未填写 API 密钥")
    !endpoint.baseUrl.startsWith("https://") ->
        ProbeOutcome.Failed(ProbeOutcome.Code.BAD_ENDPOINT, "接口地址必须是 HTTPS")
    else -> null
}
