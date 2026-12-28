package cn.jkp.qingji.ui.chat

import android.content.Intent
import android.os.Debug
import android.util.Log
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.MainActivity
import cn.jkp.qingji.QingjiApplication
import cn.jkp.qingji.core.DEEP_LINK_CHAT_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test

/** 指定 make_sessions.py --scale 的第一个会话，仅在专用测试进程验证后台回收。 */
class ChatIdleTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Suppress("DEPRECATION")
    @Test fun tabReuseAndBackgroundRelease() {
        val id = InstrumentationRegistry.getArguments().getString("idleSession")
        assumeNotNull(id)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cache = (context.applicationContext as QingjiApplication).container.chatSnapshots
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(DEEP_LINK_CHAT_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun awaitPage() {
            compose.waitUntil(10000) {
                compose.onAllNodesWithText("Perf-1-10000 ", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
        }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            awaitPage()
            val before = cache.stats()
            repeat(4) {
                compose.onNodeWithText("待办").performClick()
                compose.waitForIdle()
                compose.onNodeWithText("对话").performClick()
                awaitPage()
            }
            val after = cache.stats()
            Log.i("QingjiIdle", "before=$before after=$after pssKiB=" + Debug.getPss())
            assertEquals(4L, after.hits - before.hits)
            assertTrue(after.estimatedBytes in 1..4L * 1024 * 1024)
            // Instrumentation 会维持前台进程优先级，显式注入系统回调，单独测应用的延迟回收。
            scenario.onActivity { it.application.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) }
            Thread.sleep(2000)
            assertTrue(cache.stats().estimatedBytes > 0L)
            val deadline = android.os.SystemClock.elapsedRealtime() + 65000L
            while (cache.stats().estimatedBytes > 0 && android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(500)
            }
            Log.i("QingjiIdle", "idle=" + cache.stats() + " pssKiB=" + Debug.getPss())
            assertEquals(0L, cache.stats().estimatedBytes)
            compose.onNodeWithText("待办").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("对话").performClick()
            awaitPage()
        }
    }
}
