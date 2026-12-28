package cn.jkp.qingji.agent.transport

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class SseReaderTest {
    @Test fun fragmentedUtf8AndCoalescedEvents() {
        val bytes = "\uFEFF:ping\r\ndata: 轻\r\ndata: 记\r\n\r\ndata: ok\n\ndata: [DONE]\n\ndata: ignored\n\n".toByteArray()
        for (size in listOf(1, 2, bytes.size)) {
            val input = object : ByteArrayInputStream(bytes) {
                override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(size, len))
            }
            val events = mutableListOf<String>()
            input.readEvents { events.add(it) }
            assertEquals(listOf("轻\n记", "ok"), events)
        }
    }

    @Test(expected = InvalidStream::class)
    fun eofIsNotDone() = "data: ok\n\n".byteInputStream().readEvents {}

    @Test(expected = InvalidStream::class)
    fun errorEvent() = "event: error\n\n".byteInputStream().readEvents {}
}
