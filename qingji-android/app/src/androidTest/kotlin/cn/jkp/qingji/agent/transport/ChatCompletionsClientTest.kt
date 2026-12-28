package cn.jkp.qingji.agent.transport

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ChatCompletionsClientTest {
    private val endpoint = LlmEndpoint("model", "https://example.invalid", true)
    private val messages = JSONArray("""[{"role":"user","content":"ping"}]""")
    private val done = "data: [DONE]\n\n"
    private fun frame(delta: String, stop: String = "null") =
        "data: {\"choices\":[{\"delta\":$delta,\"finish_reason\":$stop}]}\n\n"

    private class Fake(val data: String, val status: Int = 200, val stall: Boolean = false) :
        HttpURLConnection(URL("https://example.invalid")) {
        val output = ByteArrayOutputStream()
        val closed = CountDownLatch(1)
        override fun connect() {}
        override fun usingProxy() = false
        override fun disconnect() = closed.countDown()
        override fun getOutputStream() = output
        override fun getResponseCode(): Int = if (status == -1) throw IOException() else status
        override fun getInputStream() = object : java.io.ByteArrayInputStream(data.toByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (stall && available() == 0) closed.await(3, TimeUnit.SECONDS)
                return super.read(b, off, len)
            }
        }
    }

    @Test fun textAndRequest() = runBlocking {
        val fake = Fake(frame("""{"content":"轻"}""") + frame("""{"content":"记"}""", "\"stop\"") + done)
        val seen = mutableListOf<String>()
        val result = ChatCompletionsClient { fake }.stream(endpoint, "test", messages) { seen.add(it) }
        assertEquals(listOf("轻", "记"), seen)
        assertEquals(Completion.Success("轻记", emptyList(), "stop"), result)
        val body = JSONObject(fake.output.toString())
        assertTrue(body.getBoolean("stream"))
        assertFalse(body.has("tools"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
        assertFalse(fake.closed.await(150, TimeUnit.MILLISECONDS))
    }

    @Test fun parallelCallsAndTruncation() = runBlocking {
        val start = frame("""{"tool_calls":[{"index":1,"id":"b","function":{"name":"two","arguments":"{"}},{"index":0,"id":"a","function":{"name":"one","arguments":"{}"}}]}""")
        val fake = Fake(start + frame("""{"tool_calls":[{"index":1,"function":{"arguments":"}"}}]}""", "\"tool_calls\"") + done)
        val tools = JSONArray("""[{"type":"function","function":{"name":"one"}}]""")
        val result = ChatCompletionsClient { fake }.stream(endpoint, "test", messages, tools) as Completion.Success
        assertEquals(listOf(ToolCall("a","one","{}"), ToolCall("b","two","{}")), result.calls)
        assertEquals(tools.toString(), JSONObject(fake.output.toString()).getJSONArray("tools").toString())
        val cut = Fake(start + frame("{}", "\"length\"") + done)
        assertEquals(Completion.Success("", emptyList(), "length"), ChatCompletionsClient { cut }.stream(endpoint, "test", messages))
    }

    @Test fun errors() = runBlocking {
        for ((code, expected) in listOf(-1 to "network", 401 to "unauthorized", 503 to "server_error", 200 to "bad_response")) {
            val result = ChatCompletionsClient { Fake("data: broken\n\n", code) }.stream(endpoint, "test", messages)
            assertEquals(expected, (result as Completion.Failure).code)
        }
    }

    @Test fun abnormalStreamDisconnects() = runBlocking {
        val fake = Fake("data: broken\n\n")
        val result = ChatCompletionsClient { fake }.stream(endpoint, "test", messages) as Completion.Failure
        assertEquals("bad_response", result.code)
        assertTrue(fake.closed.await(1, TimeUnit.SECONDS))
    }

    @Test fun cancelDisconnects() = runBlocking {
        val fake = Fake(frame("""{"content":"a"}"""), stall = true)
        val got = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            ChatCompletionsClient { fake }.stream(endpoint, "test", messages) { got.complete(Unit) }
        }
        withTimeout(1000) { got.await() }
        job.cancelAndJoin()
        assertTrue(fake.closed.await(1, TimeUnit.SECONDS))
    }

    @Test fun deadlines() = runBlocking {
        for (first in listOf(true, false)) {
            val fake = Fake(if (first) ":ping\n\n" + frame("""{"role":"assistant"}""") else frame("""{"content":"a"}"""), stall = true)
            val client = ChatCompletionsClient(if (first) 150 else 350, 500) { fake }
            val result = client.stream(endpoint, "test", messages) as Completion.Failure
            assertEquals("timeout", result.code)
            assertTrue(result.message.contains(if (first) "首个" else "总时长"))
            assertTrue(fake.closed.await(1, TimeUnit.SECONDS))
        }
    }
}
