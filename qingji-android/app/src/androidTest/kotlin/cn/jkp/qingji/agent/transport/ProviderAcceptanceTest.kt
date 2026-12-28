package cn.jkp.qingji.agent.transport

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.settings.*
import cn.jkp.qingji.ui.settings.LlmProviderDetailScreen
import cn.jkp.qingji.ui.theme.QingjiTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import java.io.File

class ProviderAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun liveConnection() = verify(true, false)
    @Test fun liveInvalidKey() = verify(true, true)
    @Test fun unsupported() = verify(false, false)

    private fun verify(live: Boolean, invalid: Boolean) {
        if (live) Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveProbe") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, QingjiDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File.createTempFile("probe", ".preferences_pb", context.cacheDir)
        val repo = LlmRepository(db, LlmKeyStore(PreferenceDataStoreFactory.create(scope = scope) { file }))
        try {
            val providerId = runBlocking {
                repo.ensureReady()
                val provider = checkNotNull(repo.observeCurrent().first()).provider
                if (!invalid) repo.saveKey(provider.providerKey, if (live)
                    checkNotNull(LlmKeyStore(context).apiKey(provider.providerKey)) else "fixture")
                provider.id
            }
            val probe = if (live) ChatCompletionsProbe() else ChatCompletionsProbe { _, _, _ ->
                HttpResponse(200, """{"choices":[{"message":{"content":"ok"}}]}""")
            }
            compose.setContent { QingjiTheme { LlmProviderDetailScreen(providerId, repo = repo, probe = probe) } }
            val list = compose.onNodeWithTag("llmProviderDetail")
            val dummy = "invalid-test"
            if (invalid) {
                list.performScrollToNode(hasTestTag("llmKeyAction"))
                compose.onNodeWithTag("llmKeyAction").performClick()
                compose.onNodeWithTag("llmApiKeyInput").performTextInput(dummy)
                compose.onNodeWithText("保存密钥").performClick()
                compose.waitForIdle()
            }
            list.performScrollToNode(hasText("测试连接"))
            // 页面框架先于服务商数据加载完成，等本次提供方可用再做点击断言。
            compose.waitUntil(6000) {
                compose.onAllNodes(hasText("测试连接") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("测试连接").assertIsEnabled().performClick()
            val expected = when {
                invalid -> "测试失败：密钥无效"
                live -> "支持工具调用。"
                else -> "将退回单次归纳。"
            }
            compose.waitUntil(45000) {
                compose.onAllNodes(hasText(expected, substring = true) and !hasText("测试会发", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            if (invalid) {
                // 测试失败后密钥仍保留（凭据段显示已保存），不丢失输入内容。
                list.performScrollToNode(hasText("已保存"))
                compose.onNodeWithText("已保存").assertExists()
            }
        } finally {
            scope.cancel()
            db.close()
            file.delete()
        }
    }
}
