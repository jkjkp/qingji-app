package cn.jkp.qingji.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.jkp.qingji.ui.headless.KeyboardTapPolicy
import cn.jkp.qingji.ui.headless.keyboardTapPolicy

internal enum class KeyboardTap { DismissOnly, DismissAndExecute, KeepAndExecute }

/** 兼容入口：委托给无样式交互层的 keyboardTapPolicy。 */
@Composable
internal fun Modifier.keyboardTap(action: KeyboardTap = KeyboardTap.DismissAndExecute): Modifier =
    keyboardTapPolicy(
        when (action) {
            KeyboardTap.DismissOnly -> KeyboardTapPolicy.DismissOnly
            KeyboardTap.DismissAndExecute -> KeyboardTapPolicy.DismissAndExecute
            KeyboardTap.KeepAndExecute -> KeyboardTapPolicy.KeepAndExecute
        },
    )
