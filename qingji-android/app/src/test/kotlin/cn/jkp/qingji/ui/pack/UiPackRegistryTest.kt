package cn.jkp.qingji.ui.pack

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cn.jkp.qingji.AppUiPacks
import cn.jkp.qingji.ui.packs.classic.ClassicUiPack
import cn.jkp.qingji.ui.packs.dawn.DAWN_CLASSIC_UI_PACK_ID
import cn.jkp.qingji.ui.packs.dawn.DawnClassicUiPack
import cn.jkp.qingji.ui.packs.subscriptions.SUBS_CLASSIC_UI_PACK_ID
import cn.jkp.qingji.ui.packs.subscriptions.SubsClassicUiPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiPackRegistryTest {
    @Test fun resolvesRegisteredPacksAndFallsBackToClassic() {
        assertEquals(listOf(ClassicUiPack, DawnClassicUiPack, SubsClassicUiPack), AppUiPacks.all)
        assertEquals(listOf("经典极简", "Dawn 极简", "暗夜珊瑚"), AppUiPacks.metas.map { it.displayName })
        assertEquals(ClassicUiPack.meta.id, AppUiPacks.resolve(null).meta.id)
        assertEquals(ClassicUiPack.meta.id, AppUiPacks.resolve("").meta.id)
        assertEquals(ClassicUiPack.meta.id, AppUiPacks.resolve("unknown_style").meta.id)
        assertEquals(ClassicUiPack.meta.id, AppUiPacks.resolve(DEFAULT_UI_PACK_ID).meta.id)
        assertEquals(DawnClassicUiPack.meta.id, AppUiPacks.resolve(DAWN_CLASSIC_UI_PACK_ID).meta.id)
        assertEquals(SubsClassicUiPack.meta.id, AppUiPacks.resolve(SUBS_CLASSIC_UI_PACK_ID).meta.id)
        assertEquals(STANDARD_THREE_TAB_SHELL_KEY, ClassicUiPack.shellKey)
        assertEquals(STANDARD_THREE_TAB_SHELL_KEY, DawnClassicUiPack.shellKey)
        assertEquals(STANDARD_THREE_TAB_SHELL_KEY, SubsClassicUiPack.shellKey)
    }

    @Test fun oldWorkspaceIdsSelectTheMatchingThreeTabStyle() {
        assertEquals(DawnClassicUiPack, AppUiPacks.resolve("dawn"))
        assertEquals(SubsClassicUiPack, AppUiPacks.resolve("subs_dashboard"))
        assertEquals("dawn_classic", AppUiPacks.currentId("dawn"))
        assertEquals("subs_classic", AppUiPacks.currentId("subs_dashboard"))
        for (id in listOf("classic", "dawn_classic", "subs_classic", "unknown_style")) {
            assertEquals(id, AppUiPacks.currentId(id))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyRegistry() {
        UiPackRegistry(emptyList())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateIds() {
        UiPackRegistry(listOf(ClassicUiPack, ClassicUiPack))
    }

    @Test fun everyRegisteredPackProvidesCompleteLightAndDarkTokens() {
        AppUiPacks.all.forEach { pack ->
            listOf(false, true).forEach { dark ->
                val spec = pack.themeSpec(dark)
                assertEquals(pack.meta.id, spec.id)
                assertEquals(dark, spec.isDark)
                assertEquals(10, spec.semantic.heatmapScale.size)
                assertTrue(spec.semantic.chipPalette.size >= 5)
                assertTrue(spec.surface.cardAlpha in 0.1f..1f)
            }
        }
    }

    @Test fun feedbackToastTokensMaintainElevatedContrastAcrossAllPacks() {
        fun contrast(fg: Color, bg: Color): Float {
            val l1 = maxOf(fg.luminance(), bg.luminance())
            val l2 = minOf(fg.luminance(), bg.luminance())
            return (l1 + 0.05f) / (l2 + 0.05f)
        }
        AppUiPacks.all.forEach { pack ->
            listOf(false, true).forEach { dark ->
                val spec = pack.themeSpec(dark)
                val bg = spec.semantic.feedbackBg
                val label = "${pack.meta.id}/${if (dark) "dark" else "light"}"
                assertTrue("$label feedbackBg 不应刺眼过亮", bg.luminance() < 0.1f)
                if (dark) {
                    assertTrue(
                        "$label 深色 feedbackBg 应高于画布形成浮层",
                        bg.luminance() > spec.colorScheme.background.luminance(),
                    )
                }
                assertTrue("$label feedbackBorder 应显式设置透明描边", spec.semantic.feedbackBorder.alpha > 0f)
                assertTrue("$label 正文对比度应 ≥ 4.5", contrast(spec.semantic.feedbackContent, bg) >= 4.5f)
                assertTrue("$label 操作对比度应 ≥ 4.5", contrast(spec.semantic.feedbackAction, bg) >= 4.5f)
                assertTrue("$label 错误色对比度应 ≥ 4.5", contrast(spec.semantic.feedbackError, bg) >= 4.5f)
            }
        }
    }
}
