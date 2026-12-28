package cn.jkp.qingji.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.jkp.qingji.R

internal enum class ChevronDirection { Start, End, Up, Down }

@Composable
internal fun QingjiChevron(
    modifier: Modifier = Modifier,
    direction: ChevronDirection = ChevronDirection.End,
    contentDescription: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rotation = when (direction) {
        ChevronDirection.Start -> if (rtl) 180f else 0f
        ChevronDirection.End -> if (rtl) 0f else 180f
        ChevronDirection.Up -> 90f
        ChevronDirection.Down -> -90f
    }
    Icon(painterResource(R.drawable.ic_chevron), contentDescription, modifier.rotate(rotation), tint)
}

@Composable
internal fun QingjiBackButton(onClick: () -> Unit) {
    ChevronButton("返回", ChevronDirection.Start, onClick = onClick, modifier = Modifier.keyboardTap(KeyboardTap.DismissOnly))
}

@Composable
internal fun DateStepButton(
    label: String,
    previous: Boolean,
    enabled: Boolean = true,
    iconSize: Dp = 24.dp,
    onClick: () -> Unit,
) {
    ChevronButton(label, if (previous) ChevronDirection.Start else ChevronDirection.End,
        enabled = enabled, iconSize = iconSize, onClick = onClick)
}

@Composable
private fun ChevronButton(
    label: String,
    direction: ChevronDirection,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = 24.dp,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier.size(48.dp)) {
        QingjiChevron(Modifier.size(iconSize), direction, label, LocalContentColor.current)
    }
}
