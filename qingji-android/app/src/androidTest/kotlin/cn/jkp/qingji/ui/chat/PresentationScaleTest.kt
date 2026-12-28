package cn.jkp.qingji.ui.chat

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.conversation.session.SessionMessage
import cn.jkp.qingji.data.ledger.LedgerEntryEntity
import cn.jkp.qingji.ui.ledger.ledgerDays
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.system.measureTimeMillis

class PresentationScaleTest {
    @Test fun appendAndGroup() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("perfLists") == "1")
        val zone = ZoneId.of("Asia/Shanghai")
        val entries = (30000L downTo 1L).map {
            LedgerEntryEntity(id = it, entryType = "expense", amountFen = 100, categoryId = 1,
                occurredTime = it * 60000, createTime = it, updateTime = it)
        }
        val messages = (1L..440L).map {
            SessionMessage(id = it, conversationId = "test", seq = it, turnId = (it + 1) / 2,
                role = if (it % 2 == 1L) "user" else "assistant", kind = "message",
                content = "今天的开销 $it", status = "complete", createTime = it, updateTime = it)
        }
        repeat(3) {
            var mapped = MappedChat("test", emptyList()).update(messages.take(400), emptyList(), emptyMap())
            val append = measureTimeMillis {
                for (index in 1..40) {
                    mapped = mapped.update(messages.subList(index, index + 400), emptyList(), emptyMap())
                    assertEquals(400, mapped.entries.size)
                    assertEquals(index + 400L, mapped.entries.last().id)
                }
            }
            val group = measureTimeMillis {
                val days = ledgerDays(entries, zone)
                assertEquals(30000, days.sumOf { it.second.size })
                assertEquals(30000L, days.first().second.first().id)
            }
            Log.i("QingjiPresentation", "appendMs=$append ledgerMs=$group")
        }
    }
}
