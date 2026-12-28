package cn.jkp.qingji.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.jkp.qingji.ui.headless.dismissKeyboardOutsidePolicy

/** 兼容入口：具体无样式键盘收放策略已下沉至 ui.headless。 */
@Composable
internal fun Modifier.dismissKeyboardOutside(
    onOutsideTap: (() -> Unit)? = null,
    protectOutside: Boolean = false,
    editableHeight: (() -> Float)? = null,
): Modifier = dismissKeyboardOutsidePolicy(
    onOutsideTap = onOutsideTap,
    protectOutside = protectOutside,
    editableHeight = editableHeight,
)
