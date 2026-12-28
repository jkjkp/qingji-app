package cn.jkp.qingji.data.conversation.session

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID
import kotlin.system.measureTimeMillis

/** 每回合独立提交，覆盖仅批量追加消息无法体现的回合校验成本。 */
class TurnScaleTest {
    @Test fun replayAndReadFiftyPages() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("perfTurns") == "1")
        val id = UUID.randomUUID().toString()
        val files = SessionFileStore(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        val file = files.file(id)
        check(file.createNewFile())
        try {
            file.outputStream().buffered().use { output ->
                for (i in 1L..10000L) {
                    val writer = SessionWriter(output)
                    if (i == 1L) writer.header(SessionState(id, 1))
                    writer.append(SessionTurn(i, id, "terminal", model = "sample", endpoint = "", createTime = i, updateTime = i))
                    writer.append(SessionMessage(id = i, conversationId = id, seq = i, turnId = i,
                        role = "user", kind = "message", status = "complete", content = "消息$i", createTime = i, updateTime = i))
                    writer.finish()
                }
            }
            repeat(3) {
                lateinit var state: SessionState
                val replay = measureTimeMillis { state = files.read(id) }
                assertEquals(10000, state.turns.size)
                val window = ChatWindow()
                val pages = measureTimeMillis {
                    for (page in 1..50) {
                        val rows = window.read(state, page * 40).messages
                        assertEquals(page * 40, rows.size)
                        assertEquals(10001L - page * 40, rows.last().id)
                        assertEquals("消息${rows.last().id}", rows.last().content)
                    }
                }
                Log.i("QingjiTurns", "replayMs=$replay pagesMs=$pages")
            }
        } finally {
            file.delete()
        }
    }
}
