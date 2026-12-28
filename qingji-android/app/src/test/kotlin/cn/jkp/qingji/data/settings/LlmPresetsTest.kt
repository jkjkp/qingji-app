package cn.jkp.qingji.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmPresetsTest {
    @Test fun providerPresetsAreHttpsWithUniqueKeysAndModels() {
        assertTrue(LlmPresets.ALL.isNotEmpty())
        assertEquals(LlmPresets.ALL.size, LlmPresets.ALL.map { it.providerKey }.toSet().size)
        LlmPresets.ALL.forEach { preset ->
            assertTrue(preset.baseUrl, preset.baseUrl.startsWith("https://"))
            // 探测与请求都按 base + "/chat/completions" 拼接，末尾斜杠会产生双斜杠。
            assertFalse(preset.baseUrl, preset.baseUrl.endsWith("/"))
            assertEquals(LlmPresets.OPENAI_CHAT, preset.apiProtocol)
            assertTrue(preset.models.isNotEmpty())
            assertEquals(preset.models.size, preset.models.map { it.modelKey }.toSet().size)
            preset.models.forEach {
                assertTrue(it.modelKey.isNotBlank())
                assertTrue(it.displayName.isNotBlank())
            }
        }
    }

    @Test fun deepSeekKeepsOfficialNamesAndDropsRetiredModels() {
        val deepseek = requireNotNull(LlmPresets.byKey("deepseek"))
        assertEquals("https://api.deepseek.com", deepseek.baseUrl)
        assertEquals(LlmPresets.DEFAULT_MODEL_KEY, deepseek.models.first().modelKey)
        assertNull(LlmPresets.byKey("unknown-provider"))
        // `deepseek-chat` 与 `deepseek-reasoner` 已弃用，不再出现在预设里。
        assertFalse(deepseek.models.any { it.modelKey == "deepseek-chat" || it.modelKey == "deepseek-reasoner" })
    }

    @Test fun legacyPresetIdMapsToModelKey() {
        assertEquals("deepseek-v4-pro", LlmPresets.legacyModelKey("deepseek-v4-pro"))
        // 旧库里可能存着已弃用的模型名，回落到默认模型而不是丢配置。
        assertEquals(LlmPresets.DEFAULT_MODEL_KEY, LlmPresets.legacyModelKey("deepseek-reasoner"))
        assertEquals(LlmPresets.DEFAULT_MODEL_KEY, LlmPresets.legacyModelKey(null))
    }

    @Test fun legacyToolSupportMapsToThreeStates() {
        assertEquals(ToolSupport.FULL, LlmPresets.legacyToolSupport("full"))
        assertEquals(ToolSupport.NONE, LlmPresets.legacyToolSupport("text-only"))
        assertEquals(ToolSupport.UNKNOWN, LlmPresets.legacyToolSupport("error"))
        assertNull(LlmPresets.legacyToolSupport(null))
    }
}
