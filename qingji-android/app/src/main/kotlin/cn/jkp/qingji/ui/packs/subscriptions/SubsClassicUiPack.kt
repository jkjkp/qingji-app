package cn.jkp.qingji.ui.packs.subscriptions

import androidx.compose.runtime.Composable
import cn.jkp.qingji.StandardThreeTabShell
import cn.jkp.qingji.ui.designsystem.primitives.UiComponentOverrides
import cn.jkp.qingji.ui.designsystem.tokens.QingjiThemeSpec
import cn.jkp.qingji.ui.pack.AppHostState
import cn.jkp.qingji.ui.pack.QingjiDestination
import cn.jkp.qingji.ui.pack.QingjiUiPack
import cn.jkp.qingji.ui.pack.STANDARD_THREE_TAB_SHELL_KEY
import cn.jkp.qingji.ui.pack.UiPackMeta

const val SUBS_CLASSIC_UI_PACK_ID = "subs_classic"

/** 原布局暗夜珊瑚包：保留三标签与全站既有布局，应用 `#subscriptions` 碳黑微光与珊瑚红视觉语言。 */
object SubsClassicUiPack : QingjiUiPack {
    override val meta = UiPackMeta(
        id = SUBS_CLASSIC_UI_PACK_ID,
        displayName = "暗夜珊瑚",
        subtitle = "保留原三标签布局，暗碳微光与珊瑚红强调",
    )

    override val shellKey: String = STANDARD_THREE_TAB_SHELL_KEY

    override fun themeSpec(darkTheme: Boolean): QingjiThemeSpec = subsThemeSpec(darkTheme)

    override val componentOverrides: UiComponentOverrides = SubsComponentOverrides

    @Composable
    override fun RootShell(
        host: AppHostState,
        renderDestination: @Composable (QingjiDestination, onBack: () -> Unit) -> Unit,
    ) {
        StandardThreeTabShell(host = host, renderDestination = renderDestination)
    }
}
