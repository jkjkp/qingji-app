package cn.jkp.qingji.agent.capture

import android.net.ConnectivityManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.MainActivity
import cn.jkp.qingji.QingjiApplication
import cn.jkp.qingji.data.settings.LlmKeyStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*

class NetworkRecoveryTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun reconnect() = runBlocking<Unit> {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedNetwork") == "true")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        require(LlmKeyStore(ctx).apiKey("deepseek").isNullOrBlank())
        val agent = (ctx.applicationContext as QingjiApplication).container.agentRuntime
        val network = ctx.getSystemService(ConnectivityManager::class.java)
        require(network.activeNetwork == null)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            val prefix = "离线原文测试-${java.util.UUID.randomUUID().toString().take(8)}"
            val inputs = listOf("$prefix-1", "$prefix-2", "$prefix-3")
            compose.onNodeWithText("对话").performClick()
            compose.onNodeWithContentDescription("新对话").performClick()
            for (text in inputs) {
                compose.onNode(hasSetTextAction()).performTextInput(text)
                compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
                val saved = async(Dispatchers.IO) { agent.repo.queue().first { list -> list.any { it.rawText == text } } }
                compose.waitUntil(10000) { saved.isCompleted }
                saved.await()
                compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("发送").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Failed requirement.").assertDoesNotExist()
            }
            val cid = agent.repo.sessions().first().single { it.title == inputs.first() }.id
            val queued = agent.repo.queue().first().filter { it.rawText.startsWith(prefix) }
            assertEquals(inputs, queued.map { it.rawText })
            assertTrue(queued.all { it.failReason.orEmpty().contains("网络") })
            withTimeout(35000) {
                val retried = agent.repo.queue().first { list ->
                    list.filter { it.rawText.startsWith(prefix) && it.failReason.orEmpty().contains("密钥") }
                        .map { it.id } == queued.map { it.id }
                }.filter { it.rawText.startsWith(prefix) }
                assertEquals(inputs, retried.map { it.rawText })
            }
            assertEquals(inputs, agent.repo.messages(cid).first().filter { it.role == "user" }.map { it.content })
            assertNotNull(network.activeNetwork)
        } finally { scenario.close() }
    }
}
