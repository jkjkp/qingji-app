package cn.jkp.qingji.ui.packs.dawn

import androidx.compose.runtime.Composable
import cn.jkp.qingji.StandardThreeTabShell
import cn.jkp.qingji.ui.designsystem.primitives.UiComponentOverrides
import cn.jkp.qingji.ui.designsystem.tokens.QingjiThemeSpec
import cn.jkp.qingji.ui.pack.AppHostState
import cn.jkp.qingji.ui.pack.QingjiDestination
import cn.jkp.qingji.ui.pack.QingjiUiPack
import cn.jkp.qingji.ui.pack.STANDARD_THREE_TAB_SHELL_KEY
import cn.jkp.qingji.ui.pack.UiPackMeta

const val DAWN_CLASSIC_UI_PACK_ID = "dawn_classic"

/** 原布局 Dawn 极简包：保留三标签与全站既有布局，整套切换为 Dawn 磨砂渐变视觉与微交互。 */
object DawnClassicUiPack : QingjiUiPack {
    override val meta = UiPackMeta(
        id = DAWN_CLASSIC_UI_PACK_ID,
        displayName = "Dawn 极简",
        subtitle = "保留原三标签布局，套用磨砂渐变与弹簧微交互",
    )

    override val shellKey: String = STANDARD_THREE_TAB_SHELL_KEY

    override fun themeSpec(darkTheme: Boolean): QingjiThemeSpec = dawnThemeSpec(darkTheme)

    override val componentOverrides: UiComponentOverrides = DawnComponentOverrides

    @Composable
    override fun RootShell(
        host: AppHostState,
        renderDestination: @Composable (QingjiDestination, onBack: () -> Unit) -> Unit,
    ) {
        StandardThreeTabShell(host = host, renderDestination = renderDestination)
    }
}
