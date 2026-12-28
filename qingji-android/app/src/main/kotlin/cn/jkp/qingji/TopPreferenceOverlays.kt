package cn.jkp.qingji

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import cn.jkp.qingji.ui.components.QingjiBackButton
import cn.jkp.qingji.ui.components.QingjiTopBar
import cn.jkp.qingji.ui.components.deletion.DeleteNotices
import cn.jkp.qingji.ui.components.deletion.LocalFeedbackHosted
import cn.jkp.qingji.ui.designsystem.primitives.QingjiCanvas
import cn.jkp.qingji.ui.navigation.MineRoute
import cn.jkp.qingji.ui.pack.AppHostState
import cn.jkp.qingji.ui.settings.AppearanceScreen

/**
 * 置于 `key(pack.shellKey)` 之上的顶层「设置」与「主题与风格」覆盖层：
 * 切换任意 UI 风格（含跨壳切换）时都不会销毁当前页面，保持原地预览与滚动位置。
 */
@Composable
internal fun TopPreferenceOverlays(
    host: AppHostState,
    settingsOpen: Boolean,
    appearanceOpen: Boolean,
    onCloseSettings: () -> Unit,
    onOpenAppearance: () -> Unit,
    onCloseAppearance: () -> Unit,
) {
    if (settingsOpen) {
        val mod = if (appearanceOpen) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()
        QingjiCanvas(mod) {
            CompositionLocalProvider(LocalFeedbackHosted provides true) {
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    MineHost(
                        theme = host.themeMode,
                        onThemeChange = host.onThemeModeChange,
                        modifier = Modifier.fillMaxSize(),
                        initialRoute = MineRoute.Settings,
                        onExitRoot = onCloseSettings,
                        uiStyle = host.uiStyleId,
                        availableStyles = host.availablePacks,
                        onUiStyleChange = host.onUiStyleChange,
                        onOpenAppearance = onOpenAppearance,
                    )
                    DeleteNotices()
                }
            }
        }
    }
    if (appearanceOpen) {
        BackHandler(onBack = onCloseAppearance)
        QingjiCanvas(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                QingjiTopBar(
                    title = "主题与风格",
                    navigation = { QingjiBackButton(onCloseAppearance) },
                )
                AppearanceScreen(
                    theme = host.themeMode,
                    onThemeChange = host.onThemeModeChange,
                    uiStyle = host.uiStyleId,
                    availableStyles = host.availablePacks,
                    onUiStyleChange = host.onUiStyleChange,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}
