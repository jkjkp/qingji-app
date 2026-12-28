package cn.jkp.qingji.ui.packs.classic

import androidx.compose.runtime.Composable
import cn.jkp.qingji.StandardThreeTabShell
import cn.jkp.qingji.ui.designsystem.classic.classicThemeSpec
import cn.jkp.qingji.ui.designsystem.tokens.QingjiThemeSpec
import cn.jkp.qingji.ui.pack.AppHostState
import cn.jkp.qingji.ui.pack.DEFAULT_UI_PACK_ID
import cn.jkp.qingji.ui.pack.QingjiDestination
import cn.jkp.qingji.ui.pack.QingjiUiPack
import cn.jkp.qingji.ui.pack.STANDARD_THREE_TAB_SHELL_KEY
import cn.jkp.qingji.ui.pack.UiPackMeta

/** 默认经典暖白极简 UI 包。 */
object ClassicUiPack : QingjiUiPack {
    override val meta = UiPackMeta(
        id = DEFAULT_UI_PACK_ID,
        displayName = "经典极简",
        subtitle = "暖白细线与三标签结构",
    )

    override val shellKey: String = STANDARD_THREE_TAB_SHELL_KEY

    override fun themeSpec(darkTheme: Boolean): QingjiThemeSpec = classicThemeSpec(darkTheme)

    @Composable
    override fun RootShell(
        host: AppHostState,
        renderDestination: @Composable (QingjiDestination, onBack: () -> Unit) -> Unit,
    ) {
        StandardThreeTabShell(host = host, renderDestination = renderDestination)
    }
}
