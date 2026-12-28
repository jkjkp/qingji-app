package cn.jkp.qingji.agent.transport

import androidx.test.platform.app.InstrumentationRegistry
import cn.jkp.qingji.data.database.QingjiDatabase
import cn.jkp.qingji.data.settings.LlmKeyStore
import cn.jkp.qingji.data.settings.LlmPresets
import cn.jkp.qingji.data.settings.LlmRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Explicit opt-in only. Synthetic presentation turns, never dispatch tool calls. */
class StructuredMessageExperimentTest {
    @Test fun screen() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("r1Live")
        assumeTrue(phase in listOf("screen", "narrow", "verify"))
        val limit = requireNotNull(args.getString("r1Limit")?.toIntOrNull())
        when (phase) {
            "screen" -> require(limit in 4..240 && limit % 4 == 0)
            "narrow" -> require(limit == 60)
            "verify" -> require(limit == 300)
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val plan = File(context.cacheDir, "r1-plan.jsonl").readLines().map { JSONObject(it) }
        if (phase != "screen") {
            require(plan.size == limit)
            plan.forEachIndexed { index, row ->
                require(row.getString("mode") == "C")
                require(row.getString("id").toInt() == index + 1)
            }
        } else {
            require(plan.size == 240)
            val modes = setOf("base", "A", "B", "C")
            plan.chunked(4).forEachIndexed { index, group ->
                require(group.map { it.getString("mode") }.toSet() == modes)
                require(group.all { it.getString("id") == (index + 1).toString().padStart(2, '0') })
            }
        }
        val repo = LlmRepository(QingjiDatabase.getInstance(context), LlmKeyStore(context))
        val current = checkNotNull(repo.observeCurrent().first())
        val provider = current.provider
        val preset = checkNotNull(LlmPresets.byKey(provider.providerKey))
        require(provider.baseUrl == preset.baseUrl && provider.baseUrl.startsWith("https://"))
        val endpoint = LlmEndpoint(current.model.modelKey, provider.baseUrl, preset.disableThinking)
        val key = checkNotNull(repo.apiKey(provider.providerKey))
        val output = File(context.cacheDir, "r1-results.jsonl")
        check(output.createNewFile()) { "Existing experiment results must be collected first" }
        val client = ChatCompletionsClient()
        var failures = 0
        output.bufferedWriter().use { out ->
            for (row in plan.take(limit)) {
                val mode = row.getString("mode")
                val tools = row.getJSONArray("tools")
                require(if (mode == "C") tools.length() == 1 &&
                    tools.getJSONObject(0).getJSONObject("function").getString("name") == "render_message"
                    else tools.length() == 0)
                val started = SystemClock.elapsedRealtime()
                fun elapsed() = SystemClock.elapsedRealtime() - started
                val fragments = JSONArray()
                val result = client.stream(endpoint, key, row.getJSONArray("messages"), tools) {
                    fragments.put(JSONArray().put(elapsed()).put(it.length))
                }
                val report = JSONObject().put("id", row.getString("id")).put("mode", mode)
                    .put("provider", provider.providerKey).put("model", endpoint.model)
                    .put("ms", elapsed()).put("fragments", fragments)
                when (result) {
                    is Completion.Success -> {
                        failures = 0
                        report.put("finish", result.finishReason).put("content", result.text)
                            .put("calls", JSONArray().apply {
                                result.calls.forEach { call ->
                                    put(JSONObject().put("name", call.name).put("arguments", call.arguments))
                                }
                            })
                    }
                    is Completion.Failure -> {
                        report.put("error", result.code)
                        failures++
                    }
                }
                out.appendLine(report.toString())
                out.flush()
                check(failures < 3) { "Three consecutive transport failures" }
            }
        }
    }
}
