package cn.jkp.qingji.agent.transport

import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.settings.LlmKeyStore
import cn.jkp.qingji.data.settings.LlmPresets
import cn.jkp.qingji.data.settings.LlmRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveStreamTest {
    /** 仅显式指定 liveStream=true 时使用本机配置，普通回归不发网络请求。 */
    @Test fun currentModelStreamsText() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveStream") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = LlmRepository(QingjiDatabase.getInstance(context), LlmKeyStore(context))
        val current = checkNotNull(repo.observeCurrent().first())
        val provider = current.provider
        val endpoint = LlmEndpoint(
            current.model.modelKey, provider.baseUrl,
            LlmPresets.byKey(provider.providerKey)?.disableThinking == true,
        )
        val messages = JSONArray("""[{"role":"user","content":"请只回复：流式测试成功"}]""")
        val seen = StringBuilder()
        val result = ChatCompletionsClient().stream(
            endpoint, checkNotNull(repo.apiKey(provider.providerKey)), messages,
        ) { seen.append(it) }
        if (result is Completion.Failure) error(result.code)
        assertTrue(result is Completion.Success && result.text == seen.toString() && seen.isNotBlank())
    }
}
