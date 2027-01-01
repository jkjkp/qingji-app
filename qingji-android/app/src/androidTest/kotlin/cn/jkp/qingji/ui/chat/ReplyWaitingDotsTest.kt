package cn.jkp.qingji.ui.chat

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.AppContainer
import cn.jkp.qingji.LocalAppContainer
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.ui.theme.QingjiTheme
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReplyWaitingDotsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun brightnessMovesLeftToRightAndRepeats() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            QingjiTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { Box { ReplyWaitingDots() } }
            }
        }
        // 在浅色背景上，三个圆点中最深的一个即当前强调点。
        fun strongestDot(): Int {
            val pixels = compose.onNodeWithContentDescription("正在回复").captureToImage().toPixelMap()
            return (0..2).minBy { index ->
                val x = ((2.5f + 9 * index) * pixels.width / 23).toInt()
                pixels[x, pixels.height / 2].luminance()
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(384)
        assertEquals(0, strongestDot())
        compose.mainClock.advanceTimeBy(160)
        assertEquals(1, strongestDot())
        compose.mainClock.advanceTimeBy(160)
        assertEquals(2, strongestDot())
        compose.mainClock.advanceTimeBy(880)
        assertEquals(0, strongestDot())
    }

    @Test fun dotsGiveWayToReply() = checkTurn(stop = false)
    @Test fun stopRemovesDotsInDarkTheme() = checkTurn(stop = true)

    private fun checkTurn(stop: Boolean) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(ctx, QingjiDatabase::class.java).build()
        val app = AppContainer(ctx, databaseFactory = { db })
        val coordinator = app.turnCoordinator
        val turn = runBlocking { app.turns.start("今天呢", "test", "https://example.invalid", "{}") }
        val cid = turn.conversationId
        val release = CompletableDeferred<Unit>()
        try {
            compose.setContent {
                CompositionLocalProvider(LocalAppContainer provides app) {
                    QingjiTheme(darkTheme = stop) {
                        Surface(Modifier.fillMaxSize()) { StoredChatScreen(Modifier.fillMaxSize(), cid) }
                    }
                }
            }
            compose.runOnIdle {
                coordinator.start(turn) { emit ->
                    if (!stop) emit("正在处理…")
                    release.await()
                    val answer = JSONObject().put("role", "assistant").put("content", "今天没有待办。")
                    app.turns.checkpoint(turn, "terminal", listOf(answer))
                }
            }
            compose.waitUntil(6000) {
                (stop || coordinator.partial.value.isNotBlank()) &&
                    compose.onAllNodesWithText("今天呢").fetchSemanticsNodes().isNotEmpty()
            }
            val dots = compose.onNodeWithContentDescription("正在回复")
            dots.assertIsDisplayed().assertWidthIsEqualTo(23.dp)
            compose.onNodeWithText("处理中…").assertDoesNotExist()
            compose.onNodeWithText("正在处理…").assertDoesNotExist()
            val button = compose.onNodeWithContentDescription("停止").assertIsDisplayed()
            File(ctx.cacheDir, "draft-waiting-${if (stop) "dark" else "light"}.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            if (stop) button.performClick() else release.complete(Unit)
            compose.waitUntil(6000) { coordinator.active.value == null }
            if (!stop) compose.waitUntil(6000) {
                compose.onAllNodesWithText("今天没有待办。").fetchSemanticsNodes().isNotEmpty()
            }
            dots.assertDoesNotExist()
            button.assertDoesNotExist()
        } finally {
            runBlocking {
                withContext(Dispatchers.Main) { coordinator.interruptForMessage(cid) }
                app.turns.deleteSession(cid)
            }
            db.close()
        }
    }
}
