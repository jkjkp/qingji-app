package cn.jkp.qingji.ui.chat

import cn.jkp.qingji.data.conversation.context
import android.os.Debug
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.AppContainer
import cn.jkp.qingji.LocalAppContainer
import cn.jkp.qingji.data.conversation.TurnRepository
import cn.jkp.qingji.data.conversation.session.ChatSlice
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.io.IOException

class HistoryPagingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(ctx,QingjiDatabase::class.java).build()
    private val app = AppContainer(ctx,databaseFactory={ db })
    private val repo = TurnRepository(db)
    private val created = mutableListOf<String>()
    @After fun cleanup() = runBlocking { created.forEach { repo.deleteSession(it) }; db.close() }

    private fun row(text: String?) = JSONObject().put("role",if (text==null) "tool" else "assistant")
        .put("content",text ?: "{}")
    private suspend fun seed(messages: List<JSONObject>): String {
        val t = repo.start("第一句原话","test","https://example.invalid","{}")
        created += t.conversationId
        repo.checkpoint(t,"terminal",messages)
        return t.conversationId
    }

    private fun open(id: String) {
        compose.setContent {
            CompositionLocalProvider(LocalAppContainer provides app) {
                QingjiTheme(darkTheme=false) { StoredChatScreen(Modifier.fillMaxSize(),id) }
            }
        }
    }
    private val original = hasText("第一句原话") and hasAnyAncestor(hasScrollToIndexAction())
    private fun firstVisible() {
        compose.waitUntil(6000) { compose.onAllNodes(original).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(original).assertIsDisplayed()
        compose.onNodeWithContentDescription("正在加载更早消息").assertDoesNotExist()
    }
    @Test fun e09ShortScreen() {
        open(runBlocking { seed(List(41) { row(null) }+row("短回复")) })
        firstVisible()
        compose.onNodeWithText("短回复").assertIsDisplayed()
    }
    @Test fun e09CompletelyHiddenFirstPage() {
        open(runBlocking { seed(List(81) { row(null) }) })
        firstVisible()
    }
    @Test fun e10LongControl() {
        val id=runBlocking { seed(List(41) { row(null) }+row((1..96).joinToString("\n"){"答复第${it}行"})) }
        val first=runBlocking { repo.context(id).first().id }
        open(id)
        compose.waitUntil(6000) { compose.onAllNodesWithText("答复第96行",substring=true).fetchSemanticsNodes().isNotEmpty() }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(0)
        // 前插后旧锚点仍在视口。先等消息进入列表，再滚到起点核对原文和状态。
        compose.waitUntil("原文已插入",6000) {
            list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.IndexForKey](first)==1
        }
        list.performScrollToIndex(0)
        compose.onNodeWithText("已到对话起点").assertIsDisplayed()
        firstVisible()
    }
    private suspend fun HistoryPager.await() = withTimeout(6000) { while (loading) delay(1) }
    @Test fun e11FailedReadRetryTimeoutCancelNoProgress() = runBlocking {
        val cid = seed(List(79) { row("第$it") })
        var mode = "ready"
        val pager = HistoryPager(cid,this,40,{ null },timeout=200,read = { end,size,_ ->
            when (mode) {
                "parse" -> throw org.json.JSONException("invalid frame")
                "cancelled" -> throw kotlinx.coroutines.CancellationException("cancelled by reader")
                "fail" -> throw IOException("isolated")
                "timeout" -> withContext(NonCancellable) { delay(350); ChatSlice() }
                "repeat" -> repo.historyPage(cid,null,40)
                "empty" -> ChatSlice(start=40,end=40,total=80,epoch=repo.historyPage(cid,null,40).epoch)
                else -> repo.historyPage(cid,end,size)
            }
        })
        pager.updated()
        pager.await()
        val first = requireNotNull(pager.window)
        for ((fault,expected) in listOf("fail" to PageStatus.Failed,"timeout" to PageStatus.Timeout,
            "parse" to PageStatus.Failed,"cancelled" to PageStatus.Failed,
            "repeat" to PageStatus.Stalled,"empty" to PageStatus.Stalled)) {
            mode = fault
            assertTrue(pager.load(Direction.Earlier))
            assertFalse(pager.load(Direction.Earlier))
            pager.await()
            assertEquals(expected,pager.status)
            assertSame(first,pager.window)
        }
        mode="timeout"
        pager.retry()
        yield()
        pager.cancel()
        mode="ready"
        pager.retry()
        pager.await()
        delay(400)
        assertEquals(80,pager.window!!.chat.entries.size)
        assertEquals(PageStatus.Idle,pager.status)
    }

    @Test fun reopeningWithASavedMessageLoadsItsSurroundingWindow() = runBlocking {
        val cid=seed(List(905) { row("原文$it") })
        for (id in listOf(1L,2L,8L,39L,40L,41L,89L,151L,378L,435L)) {
            val pager=HistoryPager(cid,this,40,{ id },read={ end,size,anchor -> repo.historyPage(cid,end,size,anchor) })
            pager.updated()
            pager.await()
            assertTrue(pager.window!!.chat.entries.any { it.id==id })
            assertTrue(pager.window!!.data.size<=40)
            pager.cancel()
        }
    }

    @Test fun hiddenGapDoesNotEvictAnchorAndStopsAtBudget() = runBlocking {
        val cid=seed(List(600){row(null)}+row("末条"))
        val pager=HistoryPager(cid,this,40,{ null },read={ end,size,id -> repo.historyPage(cid,end,size,id) })
        pager.updated()
        pager.await()
        pager.load(Direction.Earlier)
        pager.await()
        assertEquals(PageStatus.More,pager.status)
        assertEquals(1,pager.window!!.chat.entries.size)
        pager.retry()
        pager.await()
        assertEquals(2,pager.window!!.chat.entries.size)
        assertFalse(pager.window!!.earlier)
    }

    @Test fun newReplyWhileOlderReadFailed() = runBlocking {
        val cid=seed(List(60) { row("原文$it") })
        val pager=HistoryPager(cid,this,40,{ null },read={end,size,_ ->
            if (end!=null) throw IOException("isolated")
            repo.historyPage(cid,null,size)
        })
        pager.updated()
        pager.await()
        val good=pager.window
        assertTrue(pager.load(Direction.Earlier))
        pager.await()
        assertTrue(pager.failed)
        val next=repo.start("新问题","fixed","https://example.invalid","{}",cid)
        repo.checkpoint(next,"terminal",listOf(row("后来回复")))
        pager.updated()
        assertSame(good,pager.window)
        assertTrue(pager.newer && pager.failed)
        assertTrue(pager.load(Direction.Latest))
        pager.await()
        assertFalse(pager.newer || pager.failed)
        assertEquals("后来回复",pager.window!!.chat.entries.last().content)
    }

    @Test fun retryInPlaceAfterLocalFailure() {
        val cid=runBlocking { seed(List(41){row("第$it")}) }
        var breaks=true
        lateinit var pager: HistoryPager
        compose.setContent {
            val scope=androidx.compose.runtime.rememberCoroutineScope()
            pager=androidx.compose.runtime.remember {
                HistoryPager(cid,scope,40,{null},read={end,size,id ->
                    if (end!=null && breaks) throw IOException("simulated")
                    repo.historyPage(cid,end,size,id)
                })
            }
            androidx.compose.runtime.LaunchedEffect(pager) { pager.updated() }
            QingjiTheme(darkTheme=false) { HistoryStatus(pager,pager.window?.earlier==false) }
        }
        compose.waitUntil(6000) { pager.canLoad && pager.window!=null }
        val initial=pager.window
        compose.onNodeWithText("查看更早消息").performClick()
        compose.waitUntil(6000) { pager.failed }
        assertSame(initial,pager.window)
        compose.onNodeWithText("更早消息读取失败").assertIsDisplayed()
        compose.runOnIdle { breaks=false }
        compose.onNodeWithText("重新加载").performClick()
        compose.waitUntil(6000) { pager.window?.earlier==false }
        compose.onNodeWithText("已到对话起点").assertIsDisplayed()
        assertTrue(pager.window!!.data.containsAll(initial!!.data))
    }

    @Test fun emptySessionAndHiddenToolsWithEmptyArrays() = runBlocking {
        val none=HistoryPager("empty",this,40,{null},read={_,_,_->ChatSlice()})
        none.updated()
        none.await()
        assertTrue(none.canLoad && none.window!!.chat.entries.isEmpty())
        assertFalse(none.load(Direction.Earlier))
        val cid=seed(List(441){row(null).put("content","""{"refs":[],"items":[]}""")}+row("末条"))
        val pager=HistoryPager(cid,this,40,{null},read={end,size,id->repo.historyPage(cid,end,size,id)})
        pager.updated()
        pager.await()
        pager.load(Direction.Earlier)
        pager.await()
        assertEquals(listOf("第一句原话","末条"),pager.window!!.chat.entries.map { it.content })
    }

    @Test fun bothDirectionsAndLiveAppend() = runBlocking {
        val timings=mutableListOf<String>()
        for (n in listOf(1,40,41,50,400,500,5000)) {
            val cid=seed(List(n-1){ if (it%7==3) row(null) else row("第$it") })
            val expected=repo.context(cid).filterNot { it.role=="tool" }.map { it.id }
            val reads=mutableListOf<Long>()
            val maps=mutableListOf<Long>()
            lateinit var current: ReadingWindow
            var pss=0L
            suspend fun load(way: Direction) {
                val prior=if (way==Direction.Initial) null else current
                val before=SystemClock.elapsedRealtimeNanos()
                val old=prior?.slice
                val end=when(way) {
                    Direction.Earlier -> old!!.start
                    Direction.Later -> minOf(old!!.end+40,old.total)
                    Direction.Refresh -> old!!.end
                    else -> null
                }
                val page=repo.historyPage(cid,end,if (way==Direction.Later) end!!-old!!.end else 40)
                val mapped=SystemClock.elapsedRealtimeNanos()
                current=mergeHistory(cid,prior,page,way)
                reads+=mapped-before
                maps+=SystemClock.elapsedRealtimeNanos()-mapped
                if (reads.size%25==1) pss=maxOf(pss,Debug.getPss())
                assertTrue(current.data.size<=400)
                val ids=current.chat.entries.map { it.id }
                assertEquals(ids.distinct().sorted(),ids)
            }
            load(Direction.Initial)
            val seen=current.chat.entries.map { it.id }.toMutableSet()
            while (current.earlier) {
                load(Direction.Earlier)
                seen+=current.chat.entries.map { it.id }
            }
            assertEquals(expected,seen.sorted())
            if (n>400) {
                val anchor=current.chat.entries.first().id
                val add=repo.start("新问题","test","https://example.invalid","{}",cid)
                repo.checkpoint(add,"terminal",listOf(row("新回复")))
                load(Direction.Refresh)
                assertEquals(anchor,current.chat.entries.first().id)
            }
            val forward=current.chat.entries.map { it.id }.toMutableSet()
            while (current.later) {
                load(Direction.Later)
                forward+=current.chat.entries.map { it.id }
            }
            assertEquals(repo.context(cid).filterNot { it.role=="tool" }.map { it.id },forward.sorted())
            fun List<Long>.us(p: Double) = sorted()[((size-1)*p).toInt()]/1000
            timings+="n=$n pages=${reads.size} firstUs=${(reads.first()+maps.first())/1000} " +
                "readUs=${reads.us(.5)}/${reads.us(.95)} mapUs=${maps.us(.5)}/${maps.us(.95)} sampledPssKiB=$pss"
        }
        File(ctx.cacheDir,"history-scale.txt").writeText(timings.joinToString("\n"))
    }
}
