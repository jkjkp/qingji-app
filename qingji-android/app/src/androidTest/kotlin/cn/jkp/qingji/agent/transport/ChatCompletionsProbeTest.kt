package cn.jkp.qingji.agent.transport

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.SocketTimeoutException

@RunWith(AndroidJUnit4::class)
class ChatCompletionsProbeTest {
    private val endpoint = LlmEndpoint(
        model = "deepseek-flash", baseUrl = "https://api.deepseek.com", disableThinking = true,
    )

    @Test fun connectSendsMinimalRequestToProviderEndpoint() {
        val recorder = Recorder(HttpResponse(200, textResponse()))
        assertEquals(ProbeOutcome.Connected, ChatCompletionsProbe(recorder).connect(endpoint, "sk-test"))

        assertEquals(listOf("https://api.deepseek.com/chat/completions"), recorder.urls)
        assertFalse(recorder.bodies[0].contains("\"tools\""))
        val body = JSONObject(recorder.bodies[0])
        assertEquals("deepseek-flash", body.getString("model"))
        assertEquals("Bearer sk-test", recorder.headers[0]["Authorization"])
    }

    @Test fun probeToolsReportsSupportedWhenToolCallsComeBack() {
        val recorder = Recorder(HttpResponse(200, toolCallResponse()))
        assertEquals(ToolProbe.Supported, ChatCompletionsProbe(recorder).probeTools(endpoint, "sk-test"))

        val body = JSONObject(recorder.bodies[0])
        assertEquals("deepseek-flash", body.getString("model"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
        assertEquals(
            "qingji_probe",
            body.getJSONObject("tool_choice").getJSONObject("function").getString("name"),
        )
    }

    @Test fun probeToolsReportsUnsupportedWhenModelIgnoresTools() {
        val recorder = Recorder(HttpResponse(200, textResponse()))
        assertEquals(ToolProbe.Unsupported, ChatCompletionsProbe(recorder).probeTools(endpoint, "sk-test"))
    }

    @Test fun probeToolsTreatsRejectedToolsRequestAsUnsupported() {
        // 中转网关不认 tools 时会整体拒绝，这类情况要降级而不是报错。
        val recorder = Recorder(HttpResponse(400, """{"error":{"message":"unknown field tools"}}"""))
        assertEquals(ToolProbe.Unsupported, ChatCompletionsProbe(recorder).probeTools(endpoint, "sk-test"))
    }

    @Test fun classifiesCredentialAndServerFailures() {
        assertEquals(
            ProbeOutcome.Code.UNAUTHORIZED,
            (ChatCompletionsProbe(Recorder(HttpResponse(401, ""))).connect(endpoint, "sk") as ProbeOutcome.Failed).code,
        )
        assertEquals(
            ProbeOutcome.Code.NOT_FOUND,
            (ChatCompletionsProbe(Recorder(HttpResponse(404, ""))).connect(endpoint, "sk") as ProbeOutcome.Failed).code,
        )
        assertEquals(
            ProbeOutcome.Code.RATE_LIMIT,
            (ChatCompletionsProbe(Recorder(HttpResponse(429, ""))).connect(endpoint, "sk") as ProbeOutcome.Failed).code,
        )
        assertEquals(
            ProbeOutcome.Code.SERVER,
            (ChatCompletionsProbe(Recorder(HttpResponse(503, ""))).connect(endpoint, "sk") as ProbeOutcome.Failed).code,
        )
        assertEquals(
            ProbeOutcome.Code.REJECTED,
            (ChatCompletionsProbe(Recorder(HttpResponse(422, """{"error":{"message":"bad model"}}"""))).connect(endpoint, "sk") as ProbeOutcome.Failed).code,
        )
        // 工具探测遇到 5xx 是失败，而不是「不支持工具」。
        assertEquals(
            ToolProbe.Failed(ProbeOutcome.Code.SERVER, "服务端错误（503）"),
            ChatCompletionsProbe(Recorder(HttpResponse(503, ""))).probeTools(endpoint, "sk"),
        )
    }

    @Test fun classifiesNetworkAndMalformedResponses() {
        assertEquals(
            ProbeOutcome.Code.TIMEOUT,
            (ChatCompletionsProbe(throwOn { throw SocketTimeoutException("timeout") }).connect(endpoint, "sk") as ProbeOutcome.Failed).code,
        )
        assertEquals(
            ProbeOutcome.Code.NETWORK,
            (ChatCompletionsProbe(throwOn { throw IOException("offline") }).connect(endpoint, "sk") as ProbeOutcome.Failed).code,
        )
        assertEquals(
            ProbeOutcome.Code.BAD_RESPONSE,
            (ChatCompletionsProbe(Recorder(HttpResponse(200, "not json"))).connect(endpoint, "sk") as ProbeOutcome.Failed).code,
        )
    }

    @Test fun refusesToCallWithoutKeyOrHttps() {
        val recorder = Recorder(HttpResponse(200, textResponse()))
        val missingKey = ChatCompletionsProbe(recorder).connect(endpoint, "   ")
        assertEquals(ProbeOutcome.Code.MISSING_KEY, (missingKey as ProbeOutcome.Failed).code)

        val insecure = ChatCompletionsProbe(recorder).connect(endpoint.copy(baseUrl = "http://api.deepseek.com"), "sk")
        assertEquals(ProbeOutcome.Code.BAD_ENDPOINT, (insecure as ProbeOutcome.Failed).code)
        assertTrue(recorder.urls.isEmpty())
    }

    private class Recorder(vararg responses: HttpResponse) : HttpPost {
        private val queue = responses.toMutableList()
        val urls = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
            urls += url
            bodies += body
            this.headers += headers
            return queue.removeAt(0)
        }
    }

    private fun throwOn(block: () -> Nothing) = HttpPost { _, _, _ -> block() }

    private fun textResponse() =
        """{"choices":[{"index":0,"message":{"role":"assistant","content":"pong"},"finish_reason":"stop"}]}"""

    private fun toolCallResponse() =
        """{"choices":[{"index":0,"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"qingji_probe","arguments":"{\"ping\":\"ok\"}"}}]},"finish_reason":"tool_calls"}]}"""
}
