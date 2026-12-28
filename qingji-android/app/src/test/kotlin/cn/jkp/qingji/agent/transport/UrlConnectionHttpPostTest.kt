package cn.jkp.qingji.agent.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class UrlConnectionHttpPostTest {
    private class FakeConnection(
        private val status: Int = 200,
        private val failure: IOException? = null,
    ) : HttpURLConnection(URL("https://example.invalid")) {
        val output = ByteArrayOutputStream()
        var disconnected = false
        override fun connect() {}
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getOutputStream() = output
        override fun getResponseCode(): Int { failure?.let { throw it }; return status }
        override fun getInputStream() = ByteArrayInputStream("ok".toByteArray())
    }

    @Test
    fun successReadsResponseWithoutDisconnecting() {
        val fake = FakeConnection()
        val response = UrlConnectionHttpPost(open = { fake }).post(
            "https://example.invalid/v1/chat/completions",
            mapOf("Authorization" to "Bearer key"),
            """{"a":1}""",
        )
        assertEquals(200, response.code)
        assertEquals("ok", response.body)
        assertEquals("""{"a":1}""", fake.output.toString())
        assertFalse(fake.disconnected)
    }

    @Test
    fun failureDisconnectsConnection() {
        val fake = FakeConnection(failure = IOException("boom"))
        try {
            UrlConnectionHttpPost(open = { fake }).post(
                "https://example.invalid/v1/chat/completions",
                emptyMap(),
                "{}",
            )
            fail("expected IOException")
        } catch (e: IOException) {
            assertEquals("boom", e.message)
        }
        assertTrue(fake.disconnected)
    }
}
