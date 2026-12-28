package cn.jkp.qingji.data.conversation.session

import android.content.Context
import android.os.Debug
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.QingjiDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.system.measureTimeMillis

/** 显式性能样本，不在常规回归生成千份文件。 */
class SessionScaleTest {
    @Test fun measureDirectoryRebuildAndLongSessions() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("sessionScale") == "1")
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = File(ctx.cacheDir, UUID.randomUUID().toString())
        val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
        try {
            val files = SessionFileStore(root)
            val dao = db.sessionIndex()
            val index = SessionIndexReconciler(files, dao) { fail(it) }
            val store = SessionStore(files, index::committed)
            val id = UUID.randomUUID().toString()
            fun message(cid: String, n: Int) = SessionMessage(conversationId = cid, seq = 0,
                role = "user", kind = "message", status = "complete", content = "消息$n" + "记录".repeat(24),
                payload = "{\"role\":\"user\",\"content\":\"第 $n 条\"}", createTime = 1, updateTime = 1)
            for (i in 1..1000) {
                val cid = if (i == 1) id else UUID.randomUUID().toString()
                store.create(1, cid) { insert(message(cid, i)) }
                if (i in listOf(100, 500, 1000)) {
                    val normal = measureTimeMillis { index.reconcile() }
                    dao.clear()
                    val rebuild = measureTimeMillis { index.reconcile() }
                    assertEquals(i, dao.all().size)
                    Log.i("QingjiScale", "sessions=$i metadataMs=$normal rebuildMs=$rebuild pssKiB=${Debug.getPss()}")
                }
            }
            for (count in listOf(1000, 10000)) {
                while (store.read(id) { it.lastSeq } < count) store.write(id) {
                    repeat(minOf(100, count - state.lastSeq.toInt())) {
                        insert(message(id, state.lastSeq.toInt() + 1))
                    }
                }
                val cold = SessionStore(files)
                val replay = measureTimeMillis { assertEquals(count.toLong(), cold.read(id) { it.lastSeq }) }
                val page = measureTimeMillis {
                    repeat(10) { n -> cold.read(id) { state ->
                        assertEquals((n + 1) * 40, state.recent((n + 1) * 40).size)
                    } }
                }
                Log.i("QingjiScale", "messages=$count replayMs=$replay tenPagesMs=$page bytes=${files.file(id).length()} pssKiB=${Debug.getPss()}")
            }
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
